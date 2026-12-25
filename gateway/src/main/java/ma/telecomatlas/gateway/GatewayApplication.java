package ma.telecomatlas.gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class GatewayApplication {
    public static void main(String[] args) {
        SpringApplication.run(GatewayApplication.class, args);
    }

    /**
     * Strangler Fig : la portabilité va au nouveau service, le reste au legacy.
     * Les appels SOAP (/abo/services/**) sont contrôlés par SoapAutorisationFilter
     * avant d'être transmis au legacy, dont le code et le WSDL restent inchangés.
     */
    @Bean
    RouteLocator routes(RouteLocatorBuilder b,
                        @Value("${routes.portabilite.uri}") String portabilite,
                        @Value("${routes.legacy.uri}") String legacy) {
        return b.routes()
                .route("portabilite", r -> r.path("/api/v1/portabilites", "/api/v1/portabilites/**")
                        .uri(portabilite))
                .route("legacy", r -> r.path("/abo/**").uri(legacy))
                .build();
    }
}
