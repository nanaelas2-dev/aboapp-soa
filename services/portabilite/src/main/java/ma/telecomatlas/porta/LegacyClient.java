package ma.telecomatlas.porta;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.HtmlUtils;

/** Couche anticorruption : seul endroit qui connaît le SOAP du legacy. */
@Component
public class LegacyClient {
    private final RestClient http;

    public LegacyClient(@Value("${legacy.soap-url}") String url) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000);
        factory.setReadTimeout(5000);
        this.http = RestClient.builder().baseUrl(url).requestFactory(factory).build();
    }

    public boolean clientExiste(String codeClient) {
        return trouve("consulterClient", "codeClient", codeClient);
    }

    public boolean numeroDejaChezNous(String msisdn) {
        return trouve("clientParNumero", "msisdn", msisdn);
    }

    private boolean trouve(String operation, String parametre, String valeur) {
        String enveloppe = """
            <soapenv:Envelope xmlns:soapenv="http://schemas.xmlsoap.org/soap/envelope/" xmlns:tam="http://abo.telecomatlas.ma/">
              <soapenv:Body><tam:%1$s><%2$s>%3$s</%2$s></tam:%1$s></soapenv:Body>
            </soapenv:Envelope>""".formatted(operation, parametre, HtmlUtils.htmlEscape(valeur, "UTF-8"));
        try {
            String reponse = http.post()
                    .contentType(new MediaType("text", "xml", java.nio.charset.StandardCharsets.UTF_8))
                    .body(enveloppe)
                    .retrieve()
                    .body(String.class);
            if (reponse == null || !reponse.contains(operation + "Response")) {
                throw indisponible();
            }
            // le legacy renvoie une réponse sans élément <return> quand il ne trouve rien
            return reponse.contains("<return>");
        } catch (RestClientException e) {
            throw indisponible();
        }
    }

    private ResponseStatusException indisponible() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Legacy injoignable");
    }
}
