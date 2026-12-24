package ma.telecomatlas.porta;

import com.atlassian.oai.validator.OpenApiInteractionValidator;
import com.atlassian.oai.validator.report.LevelResolver;
import com.atlassian.oai.validator.report.ValidationReport;
import ma.telecomatlas.porta.model.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;

import static com.atlassian.oai.validator.mockmvc.OpenApiValidationMatchers.openApi;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Les réponses réelles du contrôleur sont comparées au contrat OpenAPI. */
@WebMvcTest(DemandeController.class)
@Import(SecurityConfig.class)
class ContratTest {
    @Autowired MockMvc mvc;
    @MockitoBean DemandeService demandes;
    @MockitoBean DecisionService decisions;
    @MockitoBean JwtDecoder decodeur;

    private static final String BASE = "/api/v1";
    private static final String REF = "PRT900000001";
///////////////////////////////////////////////////////
/// 
/// 
/// 
private static String resolveOpenApiSpecUrl() {
    for (String candidate : new String[]{
            "contracts/portabilite-openapi.yaml",
            "../../contracts/portabilite-openapi.yaml",
            "services/portabilite/contracts/portabilite-openapi.yaml"
    }) {
        java.nio.file.Path p = java.nio.file.Path.of(candidate);
        if (java.nio.file.Files.exists(p)) {
            return p.toAbsolutePath().normalize().toUri().toString();
        }
    }
    throw new IllegalStateException("portabilite-openapi.yaml introuvable");
}

private final ResultMatcher conforme = openApi().isValid(OpenApiInteractionValidator
        .createForSpecificationUrl(resolveOpenApiSpecUrl())
        .withLevelResolver(LevelResolver.create()
                .withLevel("validation.request", ValidationReport.Level.IGNORE).build())
        .build());

/////////////////////////////////////////////////////////////
    private static RequestPostProcessor avec(String scope) {
        return jwt().authorities(new SimpleGrantedAuthority("SCOPE_" + scope));
    }

    private static Demande demande() {
        Demande d = new Demande();
        d.setReference(REF);
        d.setCodeClient("C0010037");
        d.setMsisdn("0699000111");
        d.setOperateurDonneur(Operateur.IAM);
        d.setStatut(Statut.SAISIE);
        d.setDateDemande(LocalDate.of(2026, 12, 23));
        d.setRio("25E290693");
        return d;
    }

    @Test
    void creation() throws Exception {
        when(demandes.creer(any(), any())).thenReturn(demande());
        mvc.perform(post(BASE + "/portabilites").contextPath(BASE).with(avec("porta.write"))
                        .header("Idempotency-Key", "11111111-1111-1111-1111-111111111111")
                        .contentType("application/json")
                        .content("""
                                {"codeClient":"C0010037","msisdn":"0699000111","operateurDonneur":"IAM","rio":"25E290693"}"""))
                .andExpect(status().isCreated()).andExpect(conforme);
    }

    @Test
    void liste() throws Exception {
        PageDemandes page = new PageDemandes();
        page.setContenu(List.of(demande()));
        page.setPage(0);
        page.setSize(20);
        page.setTotal(1);
        when(demandes.lister(any(), any(), any(), anyInt(), anyInt())).thenReturn(page);
        mvc.perform(get(BASE + "/portabilites").contextPath(BASE).with(avec("porta.read")))
                .andExpect(status().isOk()).andExpect(conforme);
    }

    @Test
    void demandeInconnue() throws Exception {
        when(demandes.consulter(REF)).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Demande inconnue"));
        mvc.perform(get(BASE + "/portabilites/" + REF).contextPath(BASE).with(avec("porta.read")))
                .andExpect(status().isNotFound()).andExpect(conforme);
    }

    @Test
    void sansJeton() throws Exception {
        mvc.perform(get(BASE + "/portabilites").contextPath(BASE)).andExpect(status().isUnauthorized());
    }

    @Test
    void portageSansLeBonScope() throws Exception {
        mvc.perform(post(BASE + "/portabilites/" + REF + "/portage").contextPath(BASE).with(avec("porta.write")))
                .andExpect(status().isForbidden());
    }
}
