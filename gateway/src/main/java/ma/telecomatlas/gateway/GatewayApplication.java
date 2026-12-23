package ma.telecomatlas.gateway;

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

    /** Strangler Fig : la portabilité va au nouveau service, le reste au legacy. */
    @Bean
    RouteLocator routes(RouteLocatorBuilder b) {
        return b.routes()
                .route("portabilite", r -> r.path("/api/v1/portabilites", "/api/v1/portabilites/**")
                        .uri("http://portabilite:8080"))
                .route("legacy", r -> r.path("/abo/**").uri("http://legacy:8080"))
                .build();
    }
}
