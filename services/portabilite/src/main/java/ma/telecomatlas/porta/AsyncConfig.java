package ma.telecomatlas.porta;

import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
public class AsyncConfig {
    static final String FILE = "porta.envoi";
    static final String REBUT = "porta.envoi.dlq";

    @Bean
    Queue envoi() {
        return QueueBuilder.durable(FILE).deadLetterExchange("").deadLetterRoutingKey(REBUT).build();
    }

    @Bean
    Queue rebut() {
        return QueueBuilder.durable(REBUT).build();
    }
}
