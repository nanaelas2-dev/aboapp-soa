package ma.telecomatlas.porta;

import ma.telecomatlas.porta.model.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.*;

@Service
public class DemandeService {
    private final JdbcTemplate jdbc;
    private final LegacyClient legacy;
    private final int delai;

    public DemandeService(JdbcTemplate jdbc, LegacyClient legacy, @Value("${porta.delai-jours}") int delai) {
        this.jdbc = jdbc;
        this.legacy = legacy;
        this.delai = delai;
    }

    private final RowMapper<Demande> ligne = (rs, n) -> {
        Demande d = new Demande();
        d.setReference(rs.getString("reference"));
        d.setCodeClient(rs.getString("code_client"));
        d.setMsisdn(rs.getString("msisdn"));
        d.setOperateurDonneur(Operateur.fromValue(rs.getString("operateur")));
        d.setStatut(Statut.fromValue(rs.getString("statut")));
        d.setDateDemande(rs.getDate("date_demande").toLocalDate());
        Date portage = rs.getDate("date_portage");
        d.setDatePortage(portage == null ? null : portage.toLocalDate());
        d.setMotifRefus(rs.getString("motif_refus"));
        d.setCommentaire(rs.getString("commentaire"));
        d.setRio(rs.getString("rio"));
        d.setSaisiPar(rs.getString("saisi_par"));
        return d;
    };

    @Transactional
    public Demande creer(UUID cle, NouvelleDemande n) {
        String empreinte = empreinte(n.toString());
        var deja = jdbc.queryForList("SELECT empreinte, reference FROM idempotence WHERE cle = ?", cle.toString());
        if (!deja.isEmpty()) {
            if (!empreinte.equals(deja.get(0).get("empreinte"))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Clé d'idempotence réutilisée");
            }
            return consulter((String) deja.get(0).get("reference"));
        }
        if (!legacy.clientExiste(n.getCodeClient())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Client inconnu");
        }
        if (legacy.numeroDejaChezNous(n.getMsisdn())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Numéro déjà chez Télécom Atlas");
        }
        LocalDate aujourdhui = LocalDate.now(ZoneId.of("Africa/Casablanca"));
        LocalDate mini = aujourdhui.plusDays(delai);
        LocalDate portage = n.getDatePortageSouhaitee();
        if (portage == null || portage.isBefore(mini)) {
            portage = mini;
        }
        jdbc.update("INSERT INTO demande (code_client, msisdn, operateur, rio, statut, date_demande, date_portage, commentaire, code_boutique)"
                        + " VALUES (?,?,?,?,'SAISIE',?,?,?,?)",
                n.getCodeClient(), n.getMsisdn(), n.getOperateurDonneur().getValue(), n.getRio(),
                aujourdhui, portage, n.getCommentaire(), n.getCodeBoutique());
        Long id = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        // préfixe PRT9 : évite de heurter les références du legacy lors de la migration
        String reference = "PRT9%08d".formatted(id);
        jdbc.update("UPDATE demande SET reference = ? WHERE id = ?", reference, id);
        historiser(reference, "SAISIE");
        jdbc.update("INSERT INTO idempotence VALUES (?,?,?)", cle.toString(), empreinte, reference);
        return consulter(reference);
    }

    public Demande consulter(String reference) {
        List<Demande> l = jdbc.query("SELECT * FROM demande WHERE reference = ?", ligne, reference);
        if (l.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Demande inconnue");
        }
        Demande d = l.get(0);
        d.setHistorique(jdbc.query("SELECT h.statut, h.horodatage FROM historique_statut h JOIN demande d ON d.id = h.demande_id"
                        + " WHERE d.reference = ? ORDER BY h.id",
                (rs, n) -> {
                    var h = new DemandeHistoriqueInner();
                    h.setStatut(Statut.fromValue(rs.getString(1)));
                    h.setHorodatage(rs.getTimestamp(2).toInstant().atOffset(ZoneOffset.UTC));
                    return h;
                }, reference));
        return d;
    }

    public PageDemandes lister(List<Statut> statuts, String msisdn, String codeClient, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (statuts != null && !statuts.isEmpty()) {
            where.append(" AND statut IN (").append(String.join(",", Collections.nCopies(statuts.size(), "?"))).append(')');
            statuts.forEach(s -> args.add(s.getValue()));
        }
        if (msisdn != null) {
            where.append(" AND msisdn = ?");
            args.add(msisdn);
        }
        if (codeClient != null) {
            where.append(" AND code_client = ?");
            args.add(codeClient);
        }
        Integer total = jdbc.queryForObject("SELECT COUNT(*) FROM demande" + where, Integer.class, args.toArray());
        args.add(size);
        args.add((long) page * size);
        PageDemandes p = new PageDemandes();
        p.setContenu(jdbc.query("SELECT * FROM demande" + where + " ORDER BY date_demande, id LIMIT ? OFFSET ?", ligne, args.toArray()));
        p.setPage(page);
        p.setSize(size);
        p.setTotal(total);
        return p;
    }

    @Transactional
    public Demande annuler(String reference) {
        int n = jdbc.update("UPDATE demande SET statut = 'ANNULEE' WHERE reference = ? AND statut IN ('SAISIE','ENVOYEE','ACCEPTEE')", reference);
        if (n == 0) {
            consulter(reference); // 404 si inconnue
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Demande déjà terminée");
        }
        historiser(reference, "ANNULEE");
        return consulter(reference);
    }

    private void historiser(String reference, String statut) {
        jdbc.update("INSERT INTO historique_statut (demande_id, statut) SELECT id, ? FROM demande WHERE reference = ?", statut, reference);
    }

    private static String empreinte(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
