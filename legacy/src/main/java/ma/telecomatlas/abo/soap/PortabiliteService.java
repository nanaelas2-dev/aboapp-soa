package ma.telecomatlas.abo.soap;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.jws.WebMethod;
import javax.jws.WebParam;
import javax.jws.WebService;

import ma.telecomatlas.abo.dao.AbonnementDao;
import ma.telecomatlas.abo.dao.ClientDao;
import ma.telecomatlas.abo.domaine.Abonnement;
import ma.telecomatlas.abo.domaine.Client;
import ma.telecomatlas.abo.outils.ConfigUtil;
import ma.telecomatlas.abo.outils.DateUtil;
import ma.telecomatlas.abo.outils.MsisdnUtil;
import ma.telecomatlas.abo.portabilite.PortabiliteClient;
import ma.telecomatlas.abo.soap.types.DemandePortaInfo;
import ma.telecomatlas.abo.soap.types.Reponse;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Portabilite entrante. Les demandes sont saisies en boutique puis transmises a la main
 * a l'operateur donneur par le back-office (fax / mail), qui met a jour le statut ici.
 *
 * @author ksaidi 2015
 */
@WebService(serviceName = "PortabiliteService", targetNamespace = "http://abo.telecomatlas.ma/")
public class PortabiliteService {

    private ClientDao clientDao;
    private AbonnementDao abonnementDao;

    @WebMethod
    public Reponse saisirDemande(@WebParam(name = "demande") DemandePortaInfo info) {
        if (info == null) {
            return Reponse.ko("demande vide");
        }
        Client c = null;
        if (info.getCodeClient() != null) {
            c = clientDao.trouverParCode(info.getCodeClient());
        }
        if (c == null && info.getCin() != null) {
            c = clientDao.trouverParCin(info.getCin());
        }
        if (c == null) {
            return Reponse.ko("client inconnu, creer le client d'abord");
        }
        String num = MsisdnUtil.normaliser(info.getMsisdn());
        if (!MsisdnUtil.estMobile(num)) {
            return Reponse.ko("numero invalide : " + info.getMsisdn());
        }
        String ops = ConfigUtil.get("porta.operateurs", "IAM,MDI,WAN");
        if (info.getOperateur() == null || ops.indexOf(info.getOperateur().toUpperCase()) < 0) {
            return Reponse.ko("operateur donneur inconnu (" + ops + ")");
        }
        if (info.getRio() == null || info.getRio().trim().length() < 9) {
            return Reponse.ko("RIO invalide");
        }
        Date souhaitee = DateUtil.lireFr(info.getDatePortageSouhaitee());
        Map<String, Object> d = new HashMap<String, Object>();
        d.put("codeClient", c.getCodeClient());
        d.put("msisdn", num);
        d.put("operateurDonneur", info.getOperateur().toUpperCase());
        d.put("rio", info.getRio().trim().toUpperCase());
        d.put("datePortageSouhaitee", souhaitee == null ? null : DateUtil.versSql(souhaitee));
        d.put("commentaire", info.getCommentaire());
        try {
            return Reponse.ok(PortabiliteClient.creer(d));
        } catch (PortabiliteClient.Erreur e) {
            return Reponse.ko(e.getMessage());
        }
    }

    @WebMethod
    public DemandePortaInfo consulterDemande(@WebParam(name = "reference") String reference) {
        JsonNode d = PortabiliteClient.trouver(reference);
        return d == null ? null : versInfo(d);
    }

    @WebMethod
    public List<DemandePortaInfo> listerDemandesEnCours() {
        List<DemandePortaInfo> res = new ArrayList<DemandePortaInfo>();
        for (JsonNode d : PortabiliteClient.listerEnCours()) {
            res.add(versInfo(d));
        }
        return res;
    }

    /**
     * Mise a jour par le back-office apres reponse de l'operateur donneur.
     * Les transitions sont controlees par le service portabilite.
     */
    @WebMethod
    public Reponse changerStatut(@WebParam(name = "reference") String reference, @WebParam(name = "statut") String statut,
            @WebParam(name = "motif") String motif) {
        try {
            if ("ACCEPTEE".equals(statut) || "REFUSEE".equals(statut)) {
                PortabiliteClient.decider(reference, statut, motif);
            } else if ("PORTEE".equals(statut)) {
                PortabiliteClient.porter(reference);
            } else if ("ANNULEE".equals(statut)) {
                PortabiliteClient.annuler(reference);
            } else {
                return Reponse.ko("statut non modifiable a la main : " + statut);
            }
            return Reponse.ok(reference);
        } catch (PortabiliteClient.Erreur e) {
            return Reponse.ko(e.getMessage());
        }
    }

    @WebMethod
    public Reponse annulerDemande(@WebParam(name = "reference") String reference) {
        return changerStatut(reference, "ANNULEE", "annulation client");
    }

    private DemandePortaInfo versInfo(JsonNode d) {
        DemandePortaInfo i = new DemandePortaInfo();
        i.setReference(PortabiliteClient.texte(d, "reference"));
        i.setMsisdn(PortabiliteClient.texte(d, "msisdn"));
        i.setOperateur(PortabiliteClient.texte(d, "operateurDonneur"));
        i.setRio(PortabiliteClient.texte(d, "rio"));
        Client c = clientDao.trouverParCode(PortabiliteClient.texte(d, "codeClient"));
        if (c != null) {
            i.setCodeClient(c.getCodeClient());
            i.setCin(c.getCin());
        }
        i.setDateDemande(DateUtil.versFr(DateUtil.lireFr(PortabiliteClient.texte(d, "dateDemande"))));
        i.setDatePortageSouhaitee(DateUtil.versFr(DateUtil.lireFr(PortabiliteClient.texte(d, "datePortage"))));
        i.setStatut(PortabiliteClient.texte(d, "statut"));
        i.setMotifRefus(PortabiliteClient.texte(d, "motifRefus"));
        i.setCommentaire(PortabiliteClient.texte(d, "commentaire"));
        i.setSaisiPar(PortabiliteClient.texte(d, "saisiPar"));
        return i;
    }

    @WebMethod(exclude = true)
    public void setClientDao(ClientDao clientDao) {
        this.clientDao = clientDao;
    }

    @WebMethod(exclude = true)
    public void setAbonnementDao(AbonnementDao abonnementDao) {
        this.abonnementDao = abonnementDao;
    }
}
