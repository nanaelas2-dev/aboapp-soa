package ma.telecomatlas.porta;

import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.Map;

/** Consomme la file et transmet la demande à l'opérateur donneur. */
@Component
public class EnvoiOperateur {
    private final JdbcTemplate jdbc;
    private final RestClient http;

    public EnvoiOperateur(JdbcTemplate jdbc, @Value("${operateur.url}") String url) {
        this.jdbc = jdbc;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000);
        factory.setReadTimeout(5000);
        this.http = RestClient.builder().baseUrl(url).requestFactory(factory).build();
    }

    @RabbitListener(queues = AsyncConfig.FILE)
    public void envoyer(String reference) {
        var l = jdbc.queryForList("SELECT msisdn, operateur, rio, statut FROM demande WHERE reference = ?", reference);
        if (l.isEmpty()) {
            return;
        }
        var d = l.get(0);
        if (!"SAISIE".equals(d.get("statut")) && !"ENVOYEE".equals(d.get("statut"))) {
            return; // annulée ou déjà traitée
        }
        http.post().uri("/demandes")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("reference", reference, "msisdn", d.get("msisdn"),
                        "operateur", d.get("operateur"), "rio", d.get("rio")))
                .retrieve()
                .toBodilessEntity();
        int change = jdbc.update("UPDATE demande SET statut = 'ENVOYEE' WHERE reference = ? AND statut = 'SAISIE'", reference);
        if (change == 1) {
            jdbc.update("INSERT INTO historique_statut (demande_id, statut) SELECT id, 'ENVOYEE' FROM demande WHERE reference = ?", reference);
        }
        jdbc.update("UPDATE demande SET nb_envois = nb_envois + 1, dernier_envoi = CURRENT_TIMESTAMP(3) WHERE reference = ?", reference);
    }
}
