package de.tum.cit.aet.hephaestus.workspaces.project;

import de.tum.cit.aet.hephaestus.accounts.auth.clientsession.HostScope;
import de.tum.cit.aet.hephaestus.accounts.auth.ratelimit.AuthRateLimitFilter;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ProblemSecurityResponses;
import de.tum.cit.aet.hephaestus.platform.security.SecurityHeaders;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import de.tum.cit.aet.hephaestus.platform.web.ProblemResponse;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiSettings;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;
import org.springframework.web.filter.OncePerRequestFilter;

/** The security chain of the host API, the routes that a paired editor calls (ADR 0175). */
@Configuration(proxyBeanMethods = false)
@ConditionalOnServerRole
class HostApiSecurityConfiguration {

    /** Exact methods and paths so no other route inherits an exemption (ADR 0175). */
    private static final RequestMatcher HOST_WITHOUT_TOKEN = new OrRequestMatcher(
            // The editor asks to pair before it has a session.
            ApiPath.matchers().matcher(HttpMethod.POST, "/host/pairings"),
            // The member approves the pairing and the editor proves it holds the PKCE verifier.
            ApiPath.matchers().matcher(HttpMethod.POST, "/host/pairings/{pairingId}/session"),
            // The refresh secret renews a session even when the access token has expired.
            ApiPath.matchers().matcher(HttpMethod.POST, "/host/session/refresh"),
            // The refresh secret lets the editor end its session after the access token expires.
            ApiPath.matchers().matcher(HttpMethod.POST, "/host/session/logout"));

    /**
     * The workspace's host routes that name no team. Every other path below a workspace answers like an unknown team.
     */
    private static final Pattern HOST_WORKSPACE_ROUTE = Pattern.compile(
            "^/workspaces/([^/]+)/host/(?:practices|previews|submissions|latest-review|reviews(?:/[^/]+)?)$");

    /** The host API: the account's own routes, and the routes of a workspace. */
    private static final String[] HOST_PATHS = {ApiPath.of("/host/**"), ApiPath.of("/workspaces/*/host/**")};

    /** A host route of a workspace, with its slug. */
    private static final Pattern HOST_WORKSPACE_PATH = Pattern.compile("^/workspaces/([^/]+)/host(?:/.*)?$");

    /** A host route that names its team: {@code /workspaces/{slug}/host/teams/{teamId}} and everything below it. */
    private static final Pattern HOST_TEAM_PATH = Pattern.compile("^/workspaces/([^/]+)/host/teams/([^/]+)(?:/.*)?$");

    /**
     * The host API (ADR 0166 rules 1, 5 and 7): {@link #HOST_PATHS}, which accept a host session only as {@code
     * Authorization: Bearer}. A request that carries the session cookie is refused before any credential is read. Any
     * origin may call it, without credentials. Every request but {@link #HOST_WITHOUT_TOKEN} needs a session token:
     * CORS answers a preflight before authorization. No other chain accepts a host token: the app chain's decoder
     * refuses its audience and its {@code scope} claim.
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 7)
    SecurityFilterChain hostSecurityFilterChain(
            HttpSecurity http,
            HostSessionAuthenticator authenticator,
            PublicApiSettings auth,
            SecurityHeaders securityHeaders,
            ObjectProvider<AuthRateLimitFilter> authRateLimitFilterProvider)
            throws Exception {
        http.securityMatcher(HOST_PATHS)
                .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(csrf -> csrf.disable())
                .cors(cors -> cors.configurationSource(hostCorsConfigurationSource()))
                .exceptionHandling(errors -> errors.authenticationEntryPoint(
                                (request, response, exception) -> refuseGrant(response))
                        .accessDeniedHandler(new ProblemSecurityResponses()))
                .authorizeHttpRequests(requests -> {
                    requests.requestMatchers(HOST_WITHOUT_TOKEN).permitAll();
                    var api = ApiPath.matchers();
                    String workspace = "/workspaces/{workspaceSlug}/host";
                    String team = workspace + "/teams/{teamId}";
                    for (var method : List.of(HttpMethod.GET, HttpMethod.HEAD)) {
                        requests.requestMatchers(
                                        api.matcher(method, "/host/teams"),
                                        api.matcher(method, team),
                                        api.matcher(method, "/host/workspaces"),
                                        api.matcher(method, workspace + "/practices"))
                                .hasAuthority(HostScope.SUBMIT.authority());
                        requests.requestMatchers(
                                        api.matcher(method, team + "/latest-review"),
                                        api.matcher(method, team + "/reviews/{reviewId}"),
                                        api.matcher(method, workspace + "/latest-review"),
                                        api.matcher(method, workspace + "/reviews/{reviewId}"))
                                .hasAuthority(HostScope.READ_FEEDBACK.authority());
                    }
                    requests.requestMatchers(
                                    api.matcher(HttpMethod.POST, team + "/previews"),
                                    api.matcher(HttpMethod.POST, team + "/submissions"),
                                    api.matcher(HttpMethod.POST, team + "/reviews"),
                                    api.matcher(HttpMethod.POST, workspace + "/previews"),
                                    api.matcher(HttpMethod.POST, workspace + "/submissions"),
                                    api.matcher(HttpMethod.POST, workspace + "/reviews"),
                                    api.matcher(HttpMethod.DELETE, "/host/captures/{sourceKey}"))
                            .hasAuthority(HostScope.SUBMIT.authority());
                    requests.anyRequest().denyAll();
                })
                // Before CORS, which answers a preflight itself and ends it: a preflight with the cookie is refused
                // too.
                .addFilterBefore(new HostSessionCookieRefusal(auth.cookieName()), CorsFilter.class)
                // After CORS, so a refused grant still carries the CORS headers that let the host read the problem.
                .addFilterBefore(
                        new HostSessionAuthenticationFilter(authenticator), AnonymousAuthenticationFilter.class);
        AuthRateLimitFilter authRateLimitFilter = authRateLimitFilterProvider.getIfAvailable();
        if (authRateLimitFilter != null) {
            http.addFilterBefore(authRateLimitFilter, AuthorizationFilter.class);
        }
        securityHeaders.apply(http);
        return http.build();
    }

    /** Any origin, no credentials: a plugin iframe has origin {@code null}, and the session token is never a cookie. */
    private static CorsConfigurationSource hostCorsConfigurationSource() {
        var configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(List.of("*"));
        configuration.setAllowCredentials(false);
        configuration.setAllowedMethods(List.of("GET", "HEAD", "POST", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of(HttpHeaders.AUTHORIZATION, HttpHeaders.CONTENT_TYPE));
        configuration.setExposedHeaders(List.of(HttpHeaders.RETRY_AFTER));
        configuration.setMaxAge(Duration.ofHours(1));
        var source = new UrlBasedCorsConfigurationSource();
        for (String path : HOST_PATHS) {
            source.registerCorsConfiguration(path, configuration);
        }
        return source;
    }

    private static void refuseGrant(HttpServletResponse response) throws IOException {
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        ProblemResponse.write(response, HostSessionAuthenticator.invalidGrant());
    }

    /** Refuses a host request that carries the account session cookie, whatever else it carries (rule 7). */
    private static final class HostSessionCookieRefusal extends OncePerRequestFilter {
        private final String sessionCookieName;

        private HostSessionCookieRefusal(String sessionCookieName) {
            this.sessionCookieName = sessionCookieName;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            Cookie[] cookies = request.getCookies();
            if (cookies != null
                    && Arrays.stream(cookies).anyMatch(cookie -> sessionCookieName.equals(cookie.getName()))) {
                ProblemResponse.write(response, HostSessionAuthenticator.sessionRefused());
                return;
            }
            chain.doFilter(request, response);
        }
    }

    /**
     * Reads the host session token from {@code Authorization: Bearer} and checks rule 5 at this request. A request
     * without the header is left to the entry point (401). A route that a host calls without a token never reads it: a
     * host that pairs again may still send the token of the session that ended. An ended, unknown or foreign token
     * answers 401. A workspace's host route answers like an unknown team or an unknown workspace (404) unless it names,
     * under the workspace's current slug, a team or a workspace that the account is a member of: this runs before the
     * workspace context filter, so that filter never redirects an old slug or tells a host which workspaces exist. A
     * standing session becomes the request's principal, with the scopes granted by both the token and the client kind.
     */
    private static final class HostSessionAuthenticationFilter extends OncePerRequestFilter {
        private static final String BEARER = "bearer ";
        private final HostSessionAuthenticator authenticator;

        private HostSessionAuthenticationFilter(HostSessionAuthenticator authenticator) {
            this.authenticator = authenticator;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            String header = request.getHeader(HttpHeaders.AUTHORIZATION);
            if (HOST_WITHOUT_TOKEN.matches(request)
                    || header == null
                    || header.length() <= BEARER.length()
                    || !header.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
                chain.doFilter(request, response);
                return;
            }
            String path = Objects.requireNonNullElse(ApiPath.relative(request), "");
            boolean ofWorkspace = HOST_WORKSPACE_PATH.matcher(path).matches();
            var route = HOST_WORKSPACE_ROUTE.matcher(path);
            boolean namesNoTeam = route.matches();
            var named = namesNoTeam ? new HostSessionAuthenticator.HostPath(route.group(1), null) : teamPath(path);
            switch (authenticator.authenticate(header.substring(BEARER.length()).strip(), named)) {
                case HostSessionAuthenticator.Outcome.Invalid invalid -> refuseGrant(response);
                case HostSessionAuthenticator.Outcome.NotMember notMember ->
                    ProblemResponse.write(
                            response,
                            namesNoTeam
                                    ? HostSessionAuthenticator.unknownWorkspace()
                                    : HostSessionAuthenticator.unknownTeam());
                // A path below a workspace that is none of its host routes.
                case HostSessionAuthenticator.Outcome.Granted granted
                when ofWorkspace && named == null ->
                    ProblemResponse.write(response, HostSessionAuthenticator.unknownTeam());
                case HostSessionAuthenticator.Outcome.Granted granted -> {
                    var principal = granted.principal();
                    var context = SecurityContextHolder.createEmptyContext();
                    context.setAuthentication(new PreAuthenticatedAuthenticationToken(
                            principal,
                            null,
                            granted.scopes().stream()
                                    .map(scope -> new SimpleGrantedAuthority(scope.authority()))
                                    .toList()));
                    SecurityContextHolder.setContext(context);
                    try {
                        chain.doFilter(request, response);
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                }
            }
        }

        /** The team that a path names; null for a path that names none, or none that can be a team's id. */
        private static HostSessionAuthenticator.@Nullable HostPath teamPath(String path) {
            var team = HOST_TEAM_PATH.matcher(path);
            if (!team.matches()) {
                return null;
            }
            try {
                return new HostSessionAuthenticator.HostPath(team.group(1), UUID.fromString(team.group(2)));
            } catch (IllegalArgumentException notATeamId) {
                return null;
            }
        }
    }
}
