package ma.telecomatlas.porta;

import ma.telecomatlas.porta.model.Decision;
import ma.telecomatlas.porta.model.Demande;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class DecisionService {
    private final JdbcTemplate jdbc;
    private final DemandeService demandes;

    public DecisionService(JdbcTemplate jdbc, DemandeService demandes) {
        this.jdbc = jdbc;
        this.demandes = demandes;
    }

    @Transactional
    public Demande decider(String reference, Decision decision) {
        String statut = decision.getResultat().getValue();
        String motif = decision.getMotif();
        if ("REFUSEE".equals(statut) && (motif == null || motif.isBlank())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Motif de refus obligatoire");
        }
        return changer(reference, "ENVOYEE", statut, "REFUSEE".equals(statut) ? motif : null);
    }

    @Transactional
    public Demande porter(String reference) {
        return changer(reference, "ACCEPTEE", "PORTEE", null);
    }

    private Demande changer(String reference, String depuis, String vers, String motif) {
        int n = jdbc.update("UPDATE demande SET statut = ?, motif_refus = ? WHERE reference = ? AND statut = ?",
                vers, motif, reference, depuis);
        if (n == 0) {
            demandes.consulter(reference); // 404 si inconnue
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La demande doit être au statut " + depuis);
        }
        jdbc.update("INSERT INTO historique_statut (demande_id, statut) SELECT id, ? FROM demande WHERE reference = ?", vers, reference);
        return demandes.consulter(reference);
    }
}
