package ma.telecomatlas.gateway;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverterAdapter;
import org.springframework.security.web.server.SecurityWebFilterChain;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Capacité 2 : les services SOAP du legacy (/abo/services/**) ne sont joignables qu'avec un jeton OAuth 2.0 valide.
 * Le droit par opération (scope + rôle) est ensuite vérifié par SoapAutorisationFilter.
 * Les écrans du legacy gardent leur propre connexion, et l'API REST de portabilité
 * vérifie elle-même ses jetons : la passerelle ne change rien pour elles.
 */
@Configuration
@EnableWebFluxSecurity
public class SecurityConfig {

    @Bean
    SecurityWebFilterChain chaine(ServerHttpSecurity http) {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable) // appels machine à machine, sans session ni cookie
                .authorizeExchange(a -> a
                        .pathMatchers("/actuator/health/**", "/actuator/prometheus").permitAll()
                        .pathMatchers("/abo/services", "/abo/services/**").authenticated()
                        .anyExchange().permitAll())
                .oauth2ResourceServer(o -> o.jwt(j -> j.jwtAuthenticationConverter(convertisseur())))
                .build();
    }

    /** Scopes du jeton -> SCOPE_xxx ; rôles Keycloak (realm_access.roles) -> ROLE_xxx. */
    static Converter<Jwt, Mono<AbstractAuthenticationToken>> convertisseur() {
        var scopes = new JwtGrantedAuthoritiesConverter();
        var conv = new JwtAuthenticationConverter();
        conv.setJwtGrantedAuthoritiesConverter(jwt -> {
            List<GrantedAuthority> droits = new ArrayList<>(scopes.convert(jwt));
            Map<String, Object> realm = jwt.getClaimAsMap("realm_access");
            if (realm != null && realm.get("roles") instanceof List<?> liste) {
                liste.forEach(r -> droits.add(new SimpleGrantedAuthority("ROLE_" + r)));
            }
            return droits;
        });
        return new ReactiveJwtAuthenticationConverterAdapter(conv);
    }
}
