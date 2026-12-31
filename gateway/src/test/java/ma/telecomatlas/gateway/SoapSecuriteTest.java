package ma.telecomatlas.gateway;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Capacité 2 : le legacy (simulé par un petit serveur) n'est joignable en SOAP qu'avec le bon jeton.
 * Les jetons sont simulés (mockJwt) : on teste les règles de la passerelle, pas Keycloak.
 */
@SpringBootTest
@AutoConfigureWebTestClient
class SoapSecuriteTest {

    private static final AtomicInteger APPELS = new AtomicInteger();
    private static final AtomicReference<String> DERNIER_CORPS = new AtomicReference<>();
    private static final HttpServer LEGACY = demarrerLegacySimule();

    private static HttpServer demarrerLegacySimule() {
        try {
            HttpServer serveur = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            serveur.createContext("/", echange -> {
                APPELS.incrementAndGet();
                DERNIER_CORPS.set(new String(echange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] reponse = "<ok/>".getBytes(StandardCharsets.UTF_8);
                echange.getResponseHeaders().add("Content-Type", "text/xml");
                echange.sendResponseHeaders(200, reponse.length);
                echange.getResponseBody().write(reponse);
                echange.close();
            });
            serveur.start();
            return serveur;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void routes(DynamicPropertyRegistry registre) {
        String adresse = "http://127.0.0.1:" + LEGACY.getAddress().getPort();
        registre.add("routes.legacy.uri", () -> adresse);
        registre.add("routes.portabilite.uri", () -> adresse);
    }

    @AfterAll
    static void arreter() {
        LEGACY.stop(0);
    }

    @Autowired
    WebTestClient web;

    @BeforeEach
    void remiseAZero() {
        APPELS.set(0);
        DERNIER_CORPS.set(null);
    }

    private static String enveloppe(String operation) {
        return "<soapenv:Envelope xmlns:soapenv=\"http://schemas.xmlsoap.org/soap/envelope/\" "
                + "xmlns:abo=\"http://abo.telecomatlas.ma/\"><soapenv:Header/><soapenv:Body>"
                + "<abo:" + operation + "><arg0>x</arg0></abo:" + operation + ">"
                + "</soapenv:Body></soapenv:Envelope>";
    }

    private static SecurityMockServerConfigurers.JwtMutator jeton(String... droits) {
        GrantedAuthority[] autorites = Arrays.stream(droits)
                .map(SimpleGrantedAuthority::new).toArray(GrantedAuthority[]::new);
        return SecurityMockServerConfigurers.mockJwt().authorities(autorites);
    }

    private WebTestClient.ResponseSpec soap(String service, String corps, SecurityMockServerConfigurers.JwtMutator jeton) {
        WebTestClient client = jeton == null ? web : web.mutateWith(jeton);
        return client.post().uri("/abo/services/" + service)
                .contentType(MediaType.TEXT_XML).bodyValue(corps).exchange();
    }

    private WebTestClient.ResponseSpec abonnement(String operation, SecurityMockServerConfigurers.JwtMutator jeton) {
        return soap("AbonnementService", enveloppe(operation), jeton);
    }

    // --- authentification ---

    @Test
    void sansJetonLeServiceSoapRepond401() {
        abonnement("listerOffres", null).expectStatus().isUnauthorized();
        assertThat(APPELS).hasValue(0);
    }

    @Test
    void leWsdlExigeUnJetonMaisPasUnScopePrecis() {
        web.get().uri("/abo/services/AbonnementService?wsdl").exchange().expectStatus().isUnauthorized();
        web.mutateWith(jeton("SCOPE_abo.read")).get().uri("/abo/services/AbonnementService?wsdl")
                .exchange().expectStatus().isOk();
    }

    // --- autorisation par opération ---

    @Test
    void lectureAutoriseeEtMessageTransmisSansModification() {
        String corps = enveloppe("listerOffres");
        soap("AbonnementService", corps, jeton("SCOPE_abo.read", "ROLE_conseiller"))
                .expectStatus().isOk().expectBody(String.class).isEqualTo("<ok/>");
        assertThat(APPELS).hasValue(1);
        assertThat(DERNIER_CORPS.get()).isEqualTo(corps);
    }

    @Test
    void ecritureRefuseeAvecLeSeulScopeDeLecture() {
        abonnement("souscrire", jeton("SCOPE_abo.read", "ROLE_conseiller"))
                .expectStatus().isForbidden()
                .expectBody(String.class).value(c -> assertThat(c).contains("soap:Fault", "abo.write"));
        assertThat(APPELS).hasValue(0);
    }

    @Test
    void cheminEncodeNeContournePasLeControleDesDroits() {
        // %61 = « a » : la route et SecurityConfig lisent /abo/services, le filtre doit lire la même chose
        web.mutateWith(jeton("SCOPE_abo.read", "ROLE_conseiller")).post()
                .uri(URI.create("/%61bo/services/AbonnementService"))
                .contentType(MediaType.TEXT_XML).bodyValue(enveloppe("resilierAbonnement"))
                .exchange().expectStatus().isForbidden();
        assertThat(APPELS).hasValue(0);
    }

    @Test
    void ecritureAutoriseeAvecScopeEtRole() {
        abonnement("souscrire", jeton("SCOPE_abo.read", "SCOPE_abo.write", "ROLE_conseiller")).expectStatus().isOk();
        assertThat(APPELS).hasValue(1);
    }

    @Test
    void leClientSelfCarePeutChangerDOffreMaisPasSouscrire() {
        var client = jeton("SCOPE_abo.read", "SCOPE_abo.write", "ROLE_client");
        abonnement("changerOffre", client).expectStatus().isOk();
        abonnement("souscrire", client).expectStatus().isForbidden();
        assertThat(APPELS).hasValue(1);
    }

    @Test
    void laResiliationEstReserveeAuBackOffice() {
        abonnement("resilierAbonnement", jeton("SCOPE_abo.admin", "ROLE_conseiller")).expectStatus().isForbidden();
        abonnement("resilierAbonnement", jeton("SCOPE_abo.write", "ROLE_backoffice")).expectStatus().isForbidden();
        assertThat(APPELS).hasValue(0);
        abonnement("resilierAbonnement", jeton("SCOPE_abo.admin", "ROLE_backoffice")).expectStatus().isOk();
        assertThat(APPELS).hasValue(1);
    }

    @Test
    void uneOperationInconnueEstRefusee() {
        abonnement("supprimerToutesLesDonnees", jeton("SCOPE_abo.admin", "ROLE_backoffice")).expectStatus().isForbidden();
        assertThat(APPELS).hasValue(0);
    }

    @Test
    void leServiceDePortabiliteSoapSuitLesScopesDePortabilite() {
        soap("PortabiliteService", enveloppe("changerStatut"), jeton("SCOPE_porta.write", "ROLE_conseiller"))
                .expectStatus().isForbidden();
        soap("PortabiliteService", enveloppe("changerStatut"), jeton("SCOPE_porta.decision", "ROLE_backoffice"))
                .expectStatus().isOk();
        soap("PortabiliteService", enveloppe("consulterDemande"), jeton("SCOPE_porta.read", "ROLE_client"))
                .expectStatus().isOk();
    }

    @Test
    void unServiceInconnuEstRefuse() {
        soap("AutreService", enveloppe("listerOffres"), jeton("SCOPE_abo.read", "ROLE_conseiller"))
                .expectStatus().isForbidden();
    }

    // --- messages malformés ---

    @Test
    void unMessageQuiNEstPasDuSoapRepond400() {
        soap("AbonnementService", "pas du xml", jeton("SCOPE_abo.read", "ROLE_conseiller"))
                .expectStatus().isBadRequest();
    }

    @Test
    void uneDtdEstRefuseeContreLesEntitesExternes() {
        String piege = "<?xml version=\"1.0\"?><!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]>" + enveloppe("listerOffres");
        soap("AbonnementService", piege, jeton("SCOPE_abo.read", "ROLE_conseiller")).expectStatus().isBadRequest();
    }

    @Test
    void uneOperationDansUnAutreNamespaceEstRefusee() {
        String corps = "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"><s:Body>"
                + "<x:listerOffres xmlns:x=\"http://autre.exemple/\"/></s:Body></s:Envelope>";
        soap("AbonnementService", corps, jeton("SCOPE_abo.read", "ROLE_conseiller")).expectStatus().isBadRequest();
    }

    // --- ce que la passerelle ne change pas ---

    @Test
    void lesEcransDuLegacyGardentLeurPropreConnexion() {
        web.get().uri("/abo/index.jsp").exchange().expectStatus().isOk();
        assertThat(APPELS).hasValue(1);
    }

    @Test
    void lApiRestDePortabiliteEstTransmiseSansControleSurLaPasserelle() {
        web.get().uri("/api/v1/portabilites").exchange().expectStatus().isOk(); // le service vérifie lui-même le jeton
    }

    // --- conversion du jeton Keycloak ---

    @Test
    void lesScopesEtLesRolesDuJetonDeviennentDesAutorites() {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none")
                .claim("scope", "abo.read abo.write")
                .claim("realm_access", Map.of("roles", List.of("conseiller")))
                .build();
        var autorites = SecurityConfig.convertisseur().convert(jwt).block().getAuthorities();
        assertThat(autorites).extracting(Object::toString)
                .contains("SCOPE_abo.read", "SCOPE_abo.write", "ROLE_conseiller");
    }

    @Test
    void toutesLesOperationsDuWsdlSontClassees() {
        assertThat(SoapOperations.ABONNEMENT).hasSize(25);
        assertThat(SoapOperations.PORTABILITE).hasSize(5);
    }
}
