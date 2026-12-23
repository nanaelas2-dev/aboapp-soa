package ma.telecomatlas.porta;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorityAuthorizationManager;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain filtres(HttpSecurity http) throws Exception {
        var decision = AuthorizationManagers.allOf(
                AuthorityAuthorizationManager.<RequestAuthorizationContext>hasAuthority("SCOPE_porta.decision"),
                AuthorityAuthorizationManager.<RequestAuthorizationContext>hasAnyRole("backoffice", "operateur"));

        var roles = new JwtAuthenticationConverter();
        var scopes = new JwtGrantedAuthoritiesConverter();
        roles.setJwtGrantedAuthoritiesConverter(jwt -> {
            List<GrantedAuthority> droits = new ArrayList<>(scopes.convert(jwt));
            Map<String, Object> realm = jwt.getClaimAsMap("realm_access");
            if (realm != null && realm.get("roles") instanceof List<?> liste) {
                liste.forEach(r -> droits.add(new SimpleGrantedAuthority("ROLE_" + r)));
            }
            return droits;
        });

        return http
                .csrf(c -> c.disable()) // API sans session ni cookie
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/actuator/health/**", "/actuator/prometheus", "/error").permitAll()
                        .requestMatchers(HttpMethod.POST, "/portabilites/*/decision", "/portabilites/*/portage").access(decision)
                        .requestMatchers(HttpMethod.POST, "/portabilites", "/portabilites/*/annulation").hasAuthority("SCOPE_porta.write")
                        .requestMatchers(HttpMethod.GET, "/portabilites", "/portabilites/*").hasAuthority("SCOPE_porta.read")
                        .anyRequest().denyAll())
                .oauth2ResourceServer(o -> o.jwt(j -> j.jwtAuthenticationConverter(roles)))
                .build();
    }
}
