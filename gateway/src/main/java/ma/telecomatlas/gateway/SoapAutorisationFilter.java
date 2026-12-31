package ma.telecomatlas.gateway;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.PathContainer;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * Contrôle, pour chaque appel SOAP vers le legacy, que le jeton porte le scope et le rôle exigés par l'opération
 * (voir SoapOperations). L'opération est lue dans le premier élément du corps SOAP. Le message est ensuite
 * transmis au legacy sans aucune modification : le WSDL et le code d'AboApp restent ceux d'origine.
 */
@Component
public class SoapAutorisationFilter implements GlobalFilter, Ordered {

    private static final Logger LOG = LoggerFactory.getLogger(SoapAutorisationFilter.class);
    private static final String PREFIXE = "/abo/services/";
    private static final int TAILLE_MAX = 1_048_576;
    private static final Set<String> ENVELOPPES = Set.of(
            "http://schemas.xmlsoap.org/soap/envelope/", "http://www.w3.org/2003/05/soap-envelope");
    private static final XMLInputFactory XML = fabriqueXml();

    private static XMLInputFactory fabriqueXml() {
        XMLInputFactory f = XMLInputFactory.newFactory();
        f.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        return f;
    }

    /** Message de refus : la raison est détaillée dans le corps, mais jamais construite avec des données de l'appelant. */
    private static class Refus extends RuntimeException {
        final HttpStatus statut;
        final String code;

        Refus(HttpStatus statut, String code, String message) {
            super(message);
            this.statut = statut;
            this.code = code;
        }
    }

    @Override
    public int getOrder() {
        return -1; // avant le routage
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String chemin = cheminDecode(exchange.getRequest());
        if (!chemin.startsWith(PREFIXE)) {
            return chain.filter(exchange);
        }
        HttpMethod methode = exchange.getRequest().getMethod();
        if (HttpMethod.GET.equals(methode)) {
            return chain.filter(exchange); // WSDL : le jeton a déjà été exigé par SecurityConfig
        }
        if (!HttpMethod.POST.equals(methode)) {
            return refuser(exchange, new Refus(HttpStatus.METHOD_NOT_ALLOWED, "Client", "Méthode non autorisée"));
        }
        String service = chemin.substring(PREFIXE.length());
        int fin = service.indexOf('/');
        String nomService = fin < 0 ? service : service.substring(0, fin);

        return DataBufferUtils.join(exchange.getRequest().getBody(), TAILLE_MAX)
                .map(SoapAutorisationFilter::octets)
                .switchIfEmpty(Mono.error(new Refus(HttpStatus.BAD_REQUEST, "Client", "Message SOAP vide")))
                .onErrorMap(DataBufferLimitException.class,
                        e -> new Refus(HttpStatus.PAYLOAD_TOO_LARGE, "Client", "Message trop volumineux"))
                .flatMap(octets -> ReactiveSecurityContextHolder.getContext()
                        .map(SecurityContext::getAuthentication)
                        .switchIfEmpty(Mono.error(new Refus(HttpStatus.UNAUTHORIZED, "Client", "Authentification requise")))
                        .flatMap(auth -> {
                            verifier(nomService, octets, auth);
                            return chain.filter(exchange.mutate().request(identique(exchange, octets)).build());
                        }))
                .onErrorResume(Refus.class, r -> refuser(exchange, r));
    }

    /**
     * Chemin tel que la route (/abo/**) et SecurityConfig le lisent : segments décodés (%61bo = abo).
     * Lire le chemin brut laissait passer /%61bo/services/... sans aucun contrôle de droit.
     */
    static String cheminDecode(ServerHttpRequest requete) {
        StringBuilder chemin = new StringBuilder();
        for (PathContainer.Element element : requete.getPath().pathWithinApplication().elements()) {
            chemin.append(element instanceof PathContainer.PathSegment segment ? segment.valueToMatch() : element.value());
        }
        return chemin.toString();
    }

    private static void verifier(String service, byte[] octets, Authentication auth) {
        String operation;
        try {
            operation = operation(octets);
        } catch (XMLStreamException | IllegalArgumentException e) {
            throw new Refus(HttpStatus.BAD_REQUEST, "Client", "Message SOAP invalide");
        }
        SoapOperations.Droit droit = SoapOperations.droit(service, operation);
        if (droit == null) {
            LOG.warn("SOAP refusé : opération inconnue {}.{} ({})", propre(service), propre(operation), auth.getName());
            throw new Refus(HttpStatus.FORBIDDEN, "Client", "Opération inconnue ou non exposée");
        }
        boolean scope = possede(auth, "SCOPE_" + droit.scope());
        boolean role = droit.roles().stream().anyMatch(r -> possede(auth, "ROLE_" + r));
        if (!scope || !role) {
            LOG.warn("SOAP refusé : {}.{} exige scope {} et rôle parmi {} ({})",
                    propre(service), operation, droit.scope(), droit.roles(), auth.getName());
            throw new Refus(HttpStatus.FORBIDDEN, "Client",
                    "Accès refusé : scope " + droit.scope() + " et rôle parmi " + droit.roles() + " requis");
        }
    }

    private static boolean possede(Authentication auth, String autorite) {
        return auth.getAuthorities().stream().anyMatch(a -> autorite.equals(a.getAuthority()));
    }

    /** Nom de l'opération = premier élément du corps SOAP, dans le namespace du WSDL. */
    static String operation(byte[] octets) throws XMLStreamException {
        if (new String(octets, StandardCharsets.ISO_8859_1).contains("<!DOCTYPE")) {
            throw new IllegalArgumentException("DTD interdite");
        }
        XMLStreamReader r = XML.createXMLStreamReader(new ByteArrayInputStream(octets));
        try {
            int profondeur = 0;
            boolean dansCorps = false;
            while (r.hasNext()) {
                int evenement = r.next();
                if (evenement == XMLStreamConstants.DTD) {
                    throw new IllegalArgumentException("DTD interdite");
                }
                if (evenement == XMLStreamConstants.START_ELEMENT) {
                    profondeur++;
                    if (profondeur == 1) {
                        if (!"Envelope".equals(r.getLocalName()) || !ENVELOPPES.contains(r.getNamespaceURI())) {
                            throw new IllegalArgumentException("Pas une enveloppe SOAP");
                        }
                    } else if (profondeur == 2 && "Body".equals(r.getLocalName()) && ENVELOPPES.contains(r.getNamespaceURI())) {
                        dansCorps = true;
                    } else if (profondeur == 3 && dansCorps) {
                        if (!SoapOperations.NAMESPACE.equals(r.getNamespaceURI())) {
                            throw new IllegalArgumentException("Namespace inattendu");
                        }
                        return r.getLocalName();
                    }
                } else if (evenement == XMLStreamConstants.END_ELEMENT) {
                    if (profondeur == 2 && dansCorps) {
                        throw new IllegalArgumentException("Corps SOAP vide");
                    }
                    profondeur--;
                }
            }
            throw new IllegalArgumentException("Pas d'opération");
        } finally {
            r.close();
        }
    }

    private static byte[] octets(DataBuffer buffer) {
        byte[] octets = new byte[buffer.readableByteCount()];
        buffer.read(octets);
        DataBufferUtils.release(buffer);
        return octets;
    }

    /** Même corps, rejoué tel quel vers le legacy. */
    private static ServerHttpRequest identique(ServerWebExchange exchange, byte[] octets) {
        return new ServerHttpRequestDecorator(exchange.getRequest()) {
            @Override
            public Flux<DataBuffer> getBody() {
                return Flux.defer(() -> Flux.just(exchange.getResponse().bufferFactory().wrap(octets)));
            }
        };
    }

    private Mono<Void> refuser(ServerWebExchange exchange, Refus refus) {
        String faute = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<soap:Envelope xmlns:soap=\"http://schemas.xmlsoap.org/soap/envelope/\"><soap:Body><soap:Fault>"
                + "<faultcode>soap:" + refus.code + "</faultcode>"
                + "<faultstring>" + echapper(refus.getMessage()) + "</faultstring>"
                + "</soap:Fault></soap:Body></soap:Envelope>";
        var reponse = exchange.getResponse();
        reponse.setStatusCode(refus.statut);
        reponse.getHeaders().set("Content-Type", "text/xml;charset=UTF-8");
        return reponse.writeWith(Mono.just(reponse.bufferFactory().wrap(faute.getBytes(StandardCharsets.UTF_8))));
    }

    private static String echapper(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    /** Valeur issue de l'appelant : on ne la journalise que si elle ressemble à un identifiant. */
    private static String propre(String s) {
        return s != null && s.matches("[A-Za-z0-9_]{1,64}") ? s : "?";
    }
}
