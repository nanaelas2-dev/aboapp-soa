package ma.telecomatlas.porta;

import ma.telecomatlas.porta.api.DemandesApi;
import ma.telecomatlas.porta.model.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
public class DemandeController implements DemandesApi {
    private final DemandeService service;

    private final DecisionService decisions;

    public DemandeController(DemandeService service, DecisionService decisions) {
        this.service = service;
        this.decisions = decisions;
    }

    @Override
    public ResponseEntity<Demande> creerDemande(UUID idempotencyKey, NouvelleDemande nouvelleDemande) {
        Demande d = service.creer(idempotencyKey, nouvelleDemande);
        return ResponseEntity.status(HttpStatus.CREATED)
                .location(URI.create("/api/v1/portabilites/" + d.getReference()))
                .body(d);
    }

    @Override
    public ResponseEntity<PageDemandes> listerDemandes(List<Statut> statut, String msisdn, String codeClient, Integer page, Integer size) {
        return ResponseEntity.ok(service.lister(statut, msisdn, codeClient, page, size));
    }

    @Override
    public ResponseEntity<Demande> consulterDemande(String reference) {
        return ResponseEntity.ok(service.consulter(reference));
    }

    @Override
    public ResponseEntity<Demande> annulerDemande(String reference) {
        return ResponseEntity.ok(service.annuler(reference));
    }

    @Override
    public ResponseEntity<Demande> enregistrerDecision(String reference, Decision decision) {
        return ResponseEntity.ok(decisions.decider(reference, decision));
    }

    @Override
    public ResponseEntity<Demande> confirmerPortage(String reference) {
        return ResponseEntity.ok(decisions.porter(reference));
    }
}
