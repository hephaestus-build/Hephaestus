package de.tum.cit.aet.hephaestus.accounts.clients.config;

import de.tum.cit.aet.hephaestus.accounts.clients.authorization.McpChallenges;
import de.tum.cit.aet.hephaestus.accounts.clients.authorization.McpResources;
import de.tum.cit.aet.hephaestus.accounts.clients.authorization.McpTokenValidators;
import de.tum.cit.aet.hephaestus.accounts.signin.jwt.RevocationAwareJwtDecoder;
import de.tum.cit.aet.hephaestus.accounts.signin.ratelimit.AuthRateLimitFilter;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.SecurityHeaders;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;

@ConditionalOnServerRole
@Configuration
class McpSecurityConfig {

    private final SecurityHeaders securityHeaders;

    McpSecurityConfig(SecurityHeaders securityHeaders) {
        this.securityHeaders = securityHeaders;
    }

    /**
     * MCP discovery (RFC 8414, RFC 9728) is public and ours. It needs a chain without a resource server:
     * Spring Security 7 answers {@code /.well-known/oauth-protected-resource/**} itself on every resource-server
     * chain, with a resource taken from the request's host instead of the issuer.
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 6)
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    public SecurityFilterChain mcpDiscoverySecurityFilterChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/.well-known/oauth-authorization-server", "/.well-known/oauth-protected-resource/**")
                .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(csrf -> csrf.disable())
                .authorizeHttpRequests(requests -> requests.anyRequest().permitAll());
        securityHeaders.apply(http);
        return http.build();
    }

    /**
     * The workspace MCP endpoint (ADR 0110) accepts bearer tokens only. The session cookie is ignored, so a
     * browser cannot carry a signed-in user's cookie into a tool call, and CSRF does not apply. Its decoder is
     * the revocation-aware decoder with the MCP audience rule instead of the web app's: a web-app token never
     * reaches this endpoint, and an MCP token never reaches another.
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 5)
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    public SecurityFilterChain mcpSecurityFilterChain(
            HttpSecurity http,
            RevocationAwareJwtDecoder webAppDecoder,
            McpResources resources,
            AuthRateLimitFilter authRateLimitFilter,
            Converter<Jwt, AbstractAuthenticationToken> authenticationConverter,
            MeterRegistry meterRegistry)
            throws Exception {
        JwtDecoder decoder = webAppDecoder.forAudience(McpTokenValidators.mcpAudience(resources));
        McpChallenges challenges = new McpChallenges(resources, meterRegistry);
        http.securityMatcher(ApiPath.matchers().matcher("/workspaces/*/mcp"))
                .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(csrf -> csrf.disable())
                .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(challenges))
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .bearerTokenResolver(new DefaultBearerTokenResolver())
                        .authenticationEntryPoint(challenges)
                        .jwt(jwt -> jwt.decoder(decoder).jwtAuthenticationConverter(authenticationConverter)))
                .authorizeHttpRequests(requests -> requests.anyRequest().authenticated());
        securityHeaders.apply(http);
        // The mcp-call limit keys by the token's account, so it runs after bearer authentication.
        http.addFilterBefore(authRateLimitFilter, AuthorizationFilter.class);
        return http.build();
    }
}
