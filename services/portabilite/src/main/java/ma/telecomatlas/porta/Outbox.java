package ma.telecomatlas.porta;

import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Publie les messages en attente et relance les demandes sans réponse. */
@Component
public class Outbox {
    private final JdbcTemplate jdbc;
    private final RabbitTemplate rabbit;
    private final int delai;
    private final int maxEnvois;

    public Outbox(JdbcTemplate jdbc, RabbitTemplate rabbit,
                  @Value("${porta.relance.delai-secondes}") int delai,
                  @Value("${porta.relance.max-envois}") int maxEnvois) {
        this.jdbc = jdbc;
        this.rabbit = rabbit;
        this.delai = delai;
        this.maxEnvois = maxEnvois;
    }

    @Scheduled(fixedDelay = 2000)
    public void publier() {
        for (var m : jdbc.queryForList("SELECT id, reference FROM outbox WHERE publie_le IS NULL ORDER BY id LIMIT 50")) {
            rabbit.invoke(ops -> {
                ops.convertAndSend("", AsyncConfig.FILE, (String) m.get("reference"));
                ops.waitForConfirmsOrDie(5000);
                return null;
            });
            jdbc.update("UPDATE outbox SET publie_le = CURRENT_TIMESTAMP(3) WHERE id = ?", m.get("id"));
        }
    }

    @Scheduled(fixedDelay = 10000)
    public void relancer() {
        jdbc.update("""
                INSERT INTO outbox (reference)
                SELECT d.reference FROM demande d
                WHERE d.statut IN ('SAISIE','ENVOYEE') AND d.nb_envois < ?
                  AND NOT EXISTS (SELECT 1 FROM outbox o WHERE o.reference = d.reference
                        AND (o.publie_le IS NULL OR o.publie_le > TIMESTAMPADD(SECOND, -?, CURRENT_TIMESTAMP(3))))
                """, maxEnvois, delai);
    }
}
