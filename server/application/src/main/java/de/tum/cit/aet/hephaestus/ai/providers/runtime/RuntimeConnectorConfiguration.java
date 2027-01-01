package de.tum.cit.aet.hephaestus.ai.providers.runtime;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import org.apache.catalina.connector.Connector;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.HttpStatusAccessDeniedHandler;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

@Configuration
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
class RuntimeConnectorConfiguration {
    private final Connector connector = new Connector(TomcatServletWebServerFactory.DEFAULT_PROTOCOL);

    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> runtimePort(
            @Value("${hephaestus.runtime.port:8098}") int port) {
        connector.setPort(port);
        return factory -> factory.addAdditionalConnectors(connector);
    }

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    SecurityFilterChain runtimeSecurity(HttpSecurity http, @Value("${hephaestus.runtime.token}") String token) {
        var path = PathPatternRequestMatcher.withDefaults().matcher("/internal/runtime/**");
        byte[] expected = ("Bearer " + token).getBytes(StandardCharsets.UTF_8);
        return http.securityMatcher(
                        request -> request.getLocalPort() == connector.getLocalPort() || path.matches(request))
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // Written here and not sent as an error: the error page looks for an organization and answers 404.
                .exceptionHandling(
                        refused -> refused.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.FORBIDDEN))
                                .accessDeniedHandler(new HttpStatusAccessDeniedHandler(HttpStatus.FORBIDDEN)))
                .authorizeHttpRequests(auth -> auth.requestMatchers(HttpMethod.POST, "/internal/runtime/*")
                        .access((authentication, context) -> {
                            var request = context.getRequest();
                            var values = Collections.list(request.getHeaders(HttpHeaders.AUTHORIZATION));
                            return new AuthorizationDecision(request.getLocalPort() == connector.getLocalPort()
                                    && values.size() == 1
                                    && MessageDigest.isEqual(
                                            expected, values.getFirst().getBytes(StandardCharsets.UTF_8)));
                        })
                        .anyRequest()
                        .denyAll())
                .build();
    }
}
