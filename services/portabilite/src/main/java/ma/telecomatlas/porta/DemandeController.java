package ma.telecomatlas.porta;

import ma.telecomatlas.porta.api.DemandesApi;
import ma.telecomatlas.porta.model.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;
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
        String impose = codeClientImpose();
        if (impose != null && !impose.equals(nouvelleDemande.getCodeClient())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Un client n'agit que pour lui-même");
        }
        Demande d = service.creer(idempotencyKey, nouvelleDemande);
        return ResponseEntity.status(HttpStatus.CREATED)
                .location(URI.create("/api/v1/portabilites/" + d.getReference()))
                .body(d);
    }

    @Override
    public ResponseEntity<PageDemandes> listerDemandes(List<Statut> statut, String msisdn, String codeClient, Integer page, Integer size) {
        String impose = codeClientImpose();
        return ResponseEntity.ok(service.lister(statut, msisdn, impose != null ? impose : codeClient, page, size));
    }

    @Override
    public ResponseEntity<Demande> consulterDemande(String reference) {
        return ResponseEntity.ok(autorisee(reference));
    }

    @Override
    public ResponseEntity<Demande> annulerDemande(String reference) {
        autorisee(reference);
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

    /** Rôle client : code_client du jeton. Autres rôles : null, pas de restriction. */
    private String codeClientImpose() {
        var auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        if (auth.getAuthorities().stream().noneMatch(a -> a.getAuthority().equals("ROLE_client"))) {
            return null;
        }
        String code = auth.getToken().getClaimAsString("code_client");
        if (code == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Jeton sans code_client");
        }
        return code;
    }

    /** 404 et non 403 : un client n'apprend pas qu'une demande d'autrui existe. */
    private Demande autorisee(String reference) {
        Demande d = service.consulter(reference);
        String impose = codeClientImpose();
        if (impose != null && !impose.equals(d.getCodeClient())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Demande inconnue");
        }
        return d;
    }
}
