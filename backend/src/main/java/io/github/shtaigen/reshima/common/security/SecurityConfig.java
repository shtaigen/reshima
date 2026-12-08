package io.github.shtaigen.reshima.common.security;

import com.nimbusds.jose.util.DefaultResourceRetriever;
import com.nimbusds.jose.util.ResourceRetriever;
import io.github.shtaigen.reshima.common.error.ProblemDetailsAccessDeniedHandler;
import io.github.shtaigen.reshima.common.error.ProblemDetailsAuthenticationEntryPoint;
import io.github.shtaigen.reshima.common.error.ProblemDetailsAuthenticationFailureHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Resource server for Firebase ID tokens (ADR-006) with Problem Details for 401, 403 and 503 (ADR-005).
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    /** ADR-006: connect and read timeouts 2 s each, response size limit 50 KB (51 200 bytes, as Nimbus counts it). */
    static final int JWKS_CONNECT_TIMEOUT_MS = 2_000;
    static final int JWKS_READ_TIMEOUT_MS = 2_000;
    static final int JWKS_SIZE_LIMIT_BYTES = 50 * 1024;

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        ProblemDetailsAuthenticationEntryPoint entryPoint = new ProblemDetailsAuthenticationEntryPoint();
        ProblemDetailsAuthenticationFailureHandler failureHandler =
                new ProblemDetailsAuthenticationFailureHandler(entryPoint);

        http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(new ProblemDetailsAccessDeniedHandler())
                        .jwt(jwt -> { })
                        // The configurer has no setter for the bearer filter's failure handler.
                        .withObjectPostProcessor(new ObjectPostProcessor<BearerTokenAuthenticationFilter>() {
                            @Override
                            public <O extends BearerTokenAuthenticationFilter> O postProcess(O filter) {
                                filter.setAuthenticationFailureHandler(failureHandler);
                                return filter;
                            }
                        }))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(new ProblemDetailsAccessDeniedHandler()));
        return http.build();
    }

    @Bean
    ResourceRetriever firebaseJwksRetriever() {
        return new DefaultResourceRetriever(JWKS_CONNECT_TIMEOUT_MS, JWKS_READ_TIMEOUT_MS, JWKS_SIZE_LIMIT_BYTES);
    }

    @Bean
    JwtDecoder jwtDecoder(FirebaseProperties firebase, ResourceRetriever firebaseJwksRetriever) {
        return FirebaseJwtDecoders.create(firebase.projectId(), firebaseJwksRetriever);
    }
}
