package de.tum.cit.aet.hephaestus;

import de.tum.cit.aet.hephaestus.accounts.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.auth.clientsession.HostScope;
import de.tum.cit.aet.hephaestus.accounts.auth.clientsession.InstalledClientRegistry;
import de.tum.cit.aet.hephaestus.accounts.auth.ratelimit.AuthRateLimitFilter;
import de.tum.cit.aet.hephaestus.accounts.auth.web.PublicActivityReadRequestMatcher;
import de.tum.cit.aet.hephaestus.accounts.auth.web.PublicUsageReadRequestMatcher;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationScopeEpoch;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.platform.security.HostAddresses;
import de.tum.cit.aet.hephaestus.platform.security.SecurityHeaders;
import de.tum.cit.aet.hephaestus.platform.security.StaleAuthCookieFilter;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import de.tum.cit.aet.hephaestus.platform.web.CorsProperties;
import de.tum.cit.aet.hephaestus.platform.web.ProblemResponse;
import de.tum.cit.aet.hephaestus.platform.web.RequestReference;
import de.tum.cit.aet.hephaestus.platform.web.WebAppRequests;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.workspaces.project.HostSessionAuthenticator;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.InetAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.autoconfigure.web.server.ManagementPortType;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.convert.converter.Converter;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ProblemDetail;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.FactorGrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.security.web.authentication.session.NullAuthenticatedSessionStrategy;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.util.matcher.AndRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
@EnableMethodSecurity(prePostEnabled = true)
public class SecurityConfig {

    private final CorsProperties corsProperties;
    private final ObjectProvider<InstalledClientRegistry> installedClients;
    private final boolean devLoginEnabled;
    private final boolean cookieSecure;
    private final String authCookieName;
    private final SecurityHeaders securityHeaders;

    public SecurityConfig(
            CorsProperties corsProperties,
            ObjectProvider<InstalledClientRegistry> installedClients,
            Environment environment,
            @Value("${hephaestus.auth.dev-login-enabled:false}") boolean devLoginEnabled,
            @Value("${hephaestus.auth.cookie-secure:true}") boolean cookieSecure,
            @Value("${hephaestus.auth.cookie-name:" + AuthProperties.DEFAULT_COOKIE_NAME + "}") String authCookieName,
            SecurityHeaders securityHeaders) {
        if (!cookieSecure && (!environment.matchesProfiles("e2e") || environment.matchesProfiles("prod"))) {
            throw new IllegalStateException("hephaestus.auth.cookie-secure=false is only allowed in the 'e2e' profile "
                    + "without the 'prod' profile. The server fails closed and does not start.");
        }
        this.corsProperties = corsProperties;
        this.installedClients = installedClients;
        this.devLoginEnabled = devLoginEnabled;
        this.cookieSecure = cookieSecure;
        this.authCookieName = authCookieName;
        this.securityHeaders = securityHeaders;
    }

    interface AuthoritiesConverter extends Converter<Map<String, Object>, Collection<GrantedAuthority>> {}

    @SuppressWarnings("unchecked")
    @Bean
    AuthoritiesConverter rolesAuthoritiesConverter() {
        return claims -> {
            // Flat `roles` claim on the Hephaestus-issued JWT (ADR 0017). The role strings
            // ("app_admin", …) map 1:1 to granted authorities consumed by @PreAuthorize.
            final var roles = Optional.ofNullable((List<String>) claims.get("roles"));
            Stream<GrantedAuthority> granted = roles.map(List::stream)
                    .orElse(Stream.empty())
                    .map(SimpleGrantedAuthority::new)
                    .map(GrantedAuthority.class::cast);
            return Stream.concat(
                            Stream.concat(granted, signInFactor(claims.get("auth_time")).stream()),
                            passkeyFactor(claims.get("passkey_time")).stream())
                    .toList();
        };
    }

    /**
     * The session's {@code auth_time} as Spring Security's authorization-code factor, so a freshness
     * requirement can be declared with the framework's own {@code requireFactor(…).validDuration(…)}
     * rather than compared by hand. A token minted without {@code auth_time} carries no sign-in factor.
     * A verified passkey supplies its own separate factor.
     */
    private static Optional<GrantedAuthority> signInFactor(@Nullable Object authTime) {
        Instant issuedAt = switch (authTime) {
            case Instant instant -> instant;
            case Number epochSeconds -> Instant.ofEpochSecond(epochSeconds.longValue());
            case null, default -> null;
        };
        return Optional.ofNullable(issuedAt)
                .map(at -> FactorGrantedAuthority.withAuthority(FactorGrantedAuthority.AUTHORIZATION_CODE_AUTHORITY)
                        .issuedAt(at)
                        .build());
    }

    private static Optional<GrantedAuthority> passkeyFactor(@Nullable Object time) {
        return time instanceof Number seconds
                ? Optional.of(FactorGrantedAuthority.withAuthority(FactorGrantedAuthority.WEBAUTHN_AUTHORITY)
                        .issuedAt(Instant.ofEpochSecond(seconds.longValue()))
                        .build())
                : Optional.empty();
    }

    @Bean
    JwtAuthenticationConverter authenticationConverter(
            Converter<Map<String, Object>, Collection<GrantedAuthority>> authoritiesConverter) {
        var authenticationConverter = new JwtAuthenticationConverter();
        authenticationConverter.setJwtGrantedAuthoritiesConverter(jwt -> {
            return authoritiesConverter.convert(jwt.getClaims());
        });
        return authenticationConverter;
    }

    /** Metrics are anonymous only on the separate management listener, never on an application connector. */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 2)
    SecurityFilterChain prometheusSecurityFilterChain(HttpSecurity http, Environment environment) throws Exception {
        RequestMatcher managementListener = managementListener(environment);
        http.securityMatcher("/actuator/prometheus", "/actuator/prometheus/**")
                .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(csrf -> csrf.disable())
                .authorizeHttpRequests(requests -> requests.requestMatchers(new AndRequestMatcher(
                                managementListener,
                                EndpointRequest.to("prometheus").withHttpMethod(HttpMethod.GET)))
                        .permitAll()
                        .anyRequest()
                        .denyAll());
        return http.build();
    }

    /**
     * Matches a request that arrived on the separate management listener. A listener is its address and its port: two
     * listeners on different addresses can hold the same port number, as ephemeral ports in tests do, so the port alone
     * does not name one. The address binds once, so a host name in the setting is not resolved per request.
     */
    static RequestMatcher managementListener(Environment environment) {
        @Nullable
        InetAddress address = Binder.get(environment)
                .bind("management.server.address", InetAddress.class)
                .orElse(null);
        return request -> ManagementPortType.get(environment) == ManagementPortType.DIFFERENT
                && request.getLocalPort() == environment.getProperty("local.management.port", Integer.class, -1)
                && (address == null || address.equals(localAddress(request)));
    }

    /** The address the request arrived on: always a literal, so parsing it does no name lookup. */
    private static @Nullable InetAddress localAddress(HttpServletRequest request) {
        return HostAddresses.literal(request.getLocalAddr()).orElse(null);
    }

    /**
     * Dedicated filter chain for webhook ingress and the actuator probes. These paths carry their own auth — HMAC or a
     * token at the controller layer for webhooks, or no auth at all for health and info — and must NOT be processed by
     * the user-facing OAuth2 resource server.
     *
     * <p>Always present, so a context can boot without the resource-server JWT decoder configured.
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 4)
    SecurityFilterChain ingressSecurityFilterChain(HttpSecurity http, ObjectProvider<IntegrationManifest> integrations)
            throws Exception {
        // Only paths whose auth lives at the controller / handshake layer go on this chain.
        // Prometheus has its own listener-restricted chain. Other actuator endpoints
        // (metrics, loggers, heapdump, …) fall through to the OAuth2 chain.
        var paths = new ArrayList<>(List.of(
                "/actuator/health",
                "/actuator/health/**",
                "/actuator/info",
                "/livez",
                "/readyz",
                ApiPath.of("/oauth/callback/**")));
        paths.addAll(webhookPaths(integrations.orderedStream()));
        http.securityMatcher(paths.toArray(String[]::new))
                .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(csrf -> csrf.disable())
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .authorizeHttpRequests(requests -> requests.anyRequest().permitAll());
        // Webhook and OAuth callback responses leave through the browser-facing host, so they carry the same header
        // set.
        securityHeaders.apply(http);
        return http.build();
    }

    /**
     * The webhook paths that the integrations declare. Each one names its integration first, so that no declaration can
     * open the path of another integration or a route outside {@code /webhooks/}.
     */
    static List<String> webhookPaths(Stream<IntegrationManifest> integrations) {
        var paths = new ArrayList<String>();
        integrations.forEach(integration -> {
            String own = "/webhooks/" + integration.kind().name().toLowerCase(Locale.ROOT);
            for (String path : integration.webhookPaths()) {
                if (!path.equals(own) && !path.startsWith(own + "/")) {
                    throw new IllegalStateException(integration.kind() + " declares the webhook path " + path
                            + ", which is not " + own + " or below it");
                }
                paths.add(path);
            }
        });
        return paths;
    }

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

    /** The host API: the account's own routes, and the routes of a workspace. */
    private static final String[] HOST_PATHS = {ApiPath.of("/host/**"), ApiPath.of("/workspaces/*/host/**")};

    /** A host route of a workspace, with its slug. */
    private static final Pattern HOST_WORKSPACE_PATH = Pattern.compile("^/workspaces/([^/]+)/host(?:/.*)?$");

    /** A host route that names its team: {@code /workspaces/{slug}/host/teams/{teamId}} and everything below it. */
    private static final Pattern HOST_TEAM_PATH = Pattern.compile("^/workspaces/([^/]+)/host/teams/([^/]+)(?:/.*)?$");

    /**
     * The host API (ADR 0166 rules 1, 5 and 7): {@link #HOST_PATHS}, which accept a host session only as {@code
     * Authorization: Bearer}. A request that carries the session cookie is refused before any credential is read. Any
     * origin may call it, without credentials. Every request but {@link #HOST_WITHOUT_TOKEN} needs a session token: CORS
     * answers a preflight before authorization. Without the authenticator (no server role) it denies everything. No
     * other chain accepts a host token: the app chain's decoder refuses its audience and its {@code scope} claim.
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 7)
    SecurityFilterChain hostSecurityFilterChain(
            HttpSecurity http,
            ObjectProvider<HostSessionAuthenticator> authenticatorProvider,
            ObjectProvider<AuthRateLimitFilter> authRateLimitFilterProvider)
            throws Exception {
        HostSessionAuthenticator authenticator = authenticatorProvider.getIfAvailable();
        http.securityMatcher(HOST_PATHS)
                .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(csrf -> csrf.disable())
                .cors(cors -> cors.configurationSource(hostCorsConfigurationSource()))
                .exceptionHandling(errors -> errors.authenticationEntryPoint(
                                (request, response, exception) -> refuseGrant(response))
                        .accessDeniedHandler(new ProblemSecurityResponses()))
                .authorizeHttpRequests(requests -> {
                    if (authenticator == null) {
                        requests.anyRequest().denyAll();
                        return;
                    }
                    requests.requestMatchers(HOST_WITHOUT_TOKEN).permitAll();
                    var api = ApiPath.matchers();
                    String team = "/workspaces/{workspaceSlug}/host/teams/{teamId}";
                    for (var method : List.of(HttpMethod.GET, HttpMethod.HEAD)) {
                        requests.requestMatchers(api.matcher(method, "/host/teams"), api.matcher(method, team))
                                .hasAuthority(HostScope.SUBMIT.authority());
                        requests.requestMatchers(
                                        api.matcher(method, team + "/latest-review"),
                                        api.matcher(method, team + "/reviews/{reviewId}"))
                                .hasAuthority(HostScope.READ_FEEDBACK.authority());
                    }
                    requests.requestMatchers(
                                    api.matcher(HttpMethod.POST, team + "/previews"),
                                    api.matcher(HttpMethod.POST, team + "/submissions"),
                                    api.matcher(HttpMethod.POST, team + "/reviews"))
                            .hasAuthority(HostScope.SUBMIT.authority());
                    requests.anyRequest().denyAll();
                })
                // Before CORS, which answers a preflight itself and ends it: a preflight with the cookie is refused
                // too.
                .addFilterBefore(new HostSessionCookieRefusal(authCookieName), CorsFilter.class);
        if (authenticator != null) {
            // After CORS, so a refused grant still carries the CORS headers that let the host read the problem.
            http.addFilterBefore(
                    new HostSessionAuthenticationFilter(authenticator), AnonymousAuthenticationFilter.class);
        }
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
     * answers 401. A workspace's host route answers like an unknown team (404) unless it names, under the current slug
     * of its workspace, a team that the account is a member of: this runs before the workspace context filter, so that
     * filter never redirects an old slug or tells a host which workspaces exist. A standing session becomes the
     * request's principal, with the scopes granted by both the token and the client kind.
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
            var team = teamPath(path);
            switch (authenticator.authenticate(header.substring(BEARER.length()).strip(), team)) {
                case HostSessionAuthenticator.Outcome.Invalid invalid -> refuseGrant(response);
                case HostSessionAuthenticator.Outcome.NotMember notMember ->
                    ProblemResponse.write(response, HostSessionAuthenticator.unknownTeam());
                // A workspace has no host route beside its teams'.
                case HostSessionAuthenticator.Outcome.Granted granted
                when ofWorkspace && team == null ->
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
        private static HostSessionAuthenticator.@Nullable TeamPath teamPath(String path) {
            var team = HOST_TEAM_PATH.matcher(path);
            if (!team.matches()) {
                return null;
            }
            try {
                return new HostSessionAuthenticator.TeamPath(team.group(1), UUID.fromString(team.group(2)));
            } catch (IllegalArgumentException notATeamId) {
                return null;
            }
        }
    }

    /**
     * Application security chain (fallback after {@link #ingressSecurityFilterChain}).
     *
     * <p>The {@link JwtDecoder} is resolved via {@link ObjectProvider} when this bean is built, so
     * it sees the decoder even when it comes from Spring Boot's OAuth2 autoconfig (registered after
     * user config). {@code @ConditionalOnBean(JwtDecoder)} can't be used here: it evaluates before
     * the autoconfig decoder is registered and would drop the server role into deny-all.
     *
     * <p>Decoder present (the native-auth {@link de.tum.cit.aet.hephaestus.accounts.auth.jwt.RevocationAwareJwtDecoder},
     * ADR 0017) → wire the OAuth2 resource server with the full native-auth rules (security headers,
     * auth rate limiting, the public auth-discovery permit list). Absent (the {@code specs} profile
     * that boots without a decoder) → deny everything.
     */
    @Bean
    SecurityFilterChain appSecurityFilterChain(
            HttpSecurity http,
            ObjectProvider<JwtDecoder> jwtDecoderProvider,
            ObjectProvider<BearerTokenResolver> bearerTokenResolverProvider,
            ObjectProvider<StaleAuthCookieFilter> staleAuthCookieFilterProvider,
            Converter<Jwt, AbstractAuthenticationToken> authenticationConverter,
            ObjectProvider<AuthRateLimitFilter> authRateLimitFilterProvider)
            throws Exception {
        http.sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .cors(cors -> cors.configurationSource(corsConfigurationSource()));

        JwtDecoder jwtDecoder = jwtDecoderProvider.getIfAvailable();
        if (jwtDecoder == null) {
            // Lockdown / specs boot: no user cookie sessions exist, so CSRF is moot — disable it to
            // keep the no-decoder pod and spec generation simple.
            http.csrf(csrf -> csrf.disable());
            http.authorizeHttpRequests(requests -> {
                requests.requestMatchers(HttpMethod.OPTIONS, "/**").permitAll();
                // The specs profile needs these endpoints without a JwtDecoder.
                requests.requestMatchers("/v3/api-docs/**", "/v3/api-docs.yaml", "/swagger-ui/**", "/swagger-ui.html")
                        .permitAll();
                requests.anyRequest().denyAll();
            });
            // Same security headers as the resource-server chain — a no-decoder pod still serves
            // OpenAPI / OPTIONS / denied responses, so HSTS/CSP/COOP/etc. should apply here too.
            securityHeaders.apply(http);
            return http.build();
        }

        // Resolve the JWT from the SPA's __Host-HEPHAESTUS_AT cookie first, falling back to the
        // Authorization: Bearer header. The framework default reads ONLY the header, so without this
        // the cookie-authenticated SPA (credentials:"include", no Authorization header) is 401 on
        // every request. The resolver bean is built in the auth module (AuthJwtConfig) so this root
        // config depends only on the framework BearerTokenResolver interface. See ADR 0017.
        BearerTokenResolver bearerTokenResolver = bearerTokenResolverProvider.getIfAvailable();
        var refusals = new ProblemSecurityResponses();
        // The resource server's handlers serve requests that carry a token. This one also serves a refusal without one.
        http.exceptionHandling(exceptions -> exceptions.accessDeniedHandler(refusals));
        http.oauth2ResourceServer(resourceServer -> {
            if (bearerTokenResolver != null) {
                resourceServer.bearerTokenResolver(bearerTokenResolver);
            }
            resourceServer.authenticationEntryPoint(refusals).accessDeniedHandler(refusals);
            resourceServer.jwt(jwtConfigurer -> {
                jwtConfigurer.decoder(jwtDecoder).jwtAuthenticationConverter(authenticationConverter);
            });
        });

        StaleAuthCookieFilter staleAuthCookieFilter = staleAuthCookieFilterProvider.getIfAvailable();
        if (staleAuthCookieFilter != null) {
            http.addFilterBefore(staleAuthCookieFilter, BearerTokenAuthenticationFilter.class);
        }

        http.addFilterBefore(new RemovedUserViewFilter(), CsrfFilter.class);
        http.addFilterBefore(new PublicActivityReadFilter(), CsrfFilter.class);
        http.csrf(csrf -> csrf.spa()
                .csrfTokenRepository(csrfTokenRepository())
                // A JWT request validates an existing session; it is not a new sign-in. Resetting
                // the CSRF cookie on every authentication races concurrent requests and other tabs.
                .sessionAuthenticationStrategy(new NullAuthenticatedSessionStrategy())
                .withObjectPostProcessor(new ObjectPostProcessor<CsrfFilter>() {
                    @Override
                    public <O extends CsrfFilter> O postProcess(O filter) {
                        // Resource-server initialization exempts all resolved tokens, including cookies.
                        // Set the matcher after initialization to retain CSRF checks for cookie auth.
                        filter.setRequireCsrfProtectionMatcher(SecurityConfig.this::requiresCsrf);
                        filter.setAccessDeniedHandler((request, response, exception) -> {
                            var problem = ProblemDetail.forStatus(403);
                            problem.setType(ProblemType.CSRF_TOKEN_REJECTED.uri());
                            problem.setTitle("Invalid CSRF token");
                            ProblemResponse.write(response, problem);
                        });
                        return filter;
                    }
                }));
        // Security headers (HSTS, CSP (enforced), COOP, COEP, Referrer-Policy,
        // X-Content-Type-Options) for the user-facing resource-server chain.
        securityHeaders.apply(http);

        // Register after authentication so account-scoped buckets can use the principal.
        AuthRateLimitFilter authRateLimitFilter = authRateLimitFilterProvider.getIfAvailable();
        if (authRateLimitFilter != null) {
            http.addFilterBefore(authRateLimitFilter, AuthorizationFilter.class);
        }

        http.authorizeHttpRequests(requests -> {
            // CORS preflight requests must be permitted for cross-origin requests to work.
            // Without this, OPTIONS requests are rejected with 403 before CORS headers can be added.
            requests.requestMatchers(HttpMethod.OPTIONS, "/**").permitAll();
            // The container's ERROR dispatch (forward to /error) is re-secured by this chain. Without
            // permitting it, an error raised on a protected endpoint (e.g. a 403 from the CsrfFilter)
            // gets overwritten by a 401 when the anonymous /error forward is denied. Permit it so the
            // ORIGINAL status is preserved. The error view carries no sensitive data.
            requests.requestMatchers("/error").permitAll();
            requests.requestMatchers(EMAIL_UNSUBSCRIBE_MATCHER).permitAll();
            // NOTE: the webhook paths that the integrations declare, /api/oauth/callback/** and
            // /actuator/health|info are claimed by higher-precedence chains and NEVER reach this fallback chain:
            //   - the webhook paths that the integrations declare + /api/oauth/callback/**
            //     → ingressSecurityFilterChain (the highest-precedence chain that matches by path).
            //     Any other path below /webhooks/ reaches this chain and needs a sign-in.
            //   - the OAuth sign-in endpoints (OAuthLoginPaths) + /api/auth/login|error → AuthSecurityConfig
            // Spring dispatches to the FIRST matching SecurityFilterChain only, so permitAll rules for
            // those paths here would be dead code. Their controller-layer auth (HMAC, shared token,
            // signed state) is unaffected.
            // Dev-only: permit the passwordless dev sign-in (pre-auth POST) when explicitly enabled
            // (defaults to false; fail-closed in prod — see DevLoginService). Same canonical matcher as
            // the CSRF carve-out below so they cannot drift.
            if (devLoginEnabled) {
                requests.requestMatchers(DEV_LOGIN_MATCHER).permitAll();
                requests.requestMatchers(DEV_CLIENT_LOGIN_MATCHER).permitAll();
            }
            // OpenAPI documentation endpoints (public for spec generation and dev access)
            requests.requestMatchers("/v3/api-docs/**", "/v3/api-docs.yaml", "/swagger-ui/**", "/swagger-ui.html")
                    .permitAll();
            var api = ApiPath.matchers();
            // Public auth discovery (accounts.auth module, ADR 0017): identity-provider list for the
            // login UI plus OIDC issuer metadata + JWKS. The OAuth login kickoff/callback paths
            // (/auth/login, /auth/error and OAuthLoginPaths) are owned
            // by AuthSecurityConfig's higher-precedence chain and never reach this one.
            requests.requestMatchers(api.matcher(HttpMethod.GET, "/identity-providers"))
                    .permitAll();
            requests.requestMatchers(api.matcher(HttpMethod.GET, "/.well-known/**"))
                    .permitAll();
            // Installed-client sessions authenticate with a secret in the body (a handoff code with its
            // PKCE verifier, or a refresh secret), never with a cookie; see ClientSessionController.
            // Exact matchers, so a later endpoint under /auth/client never inherits public access.
            requests.requestMatchers(CLIENT_CONFIGURATION_MATCHER).permitAll();
            requests.requestMatchers(CLIENT_SESSION_MATCHER).permitAll();
            // The MCP authorization endpoint redirects a signed-out browser to sign in, and the token endpoint
            // authenticates by the code or refresh secret in its body (ADR 0110). Exact matchers again.
            requests.requestMatchers(MCP_AUTHORIZE_MATCHER, MCP_TOKEN_MATCHER).permitAll();
            // Public workspace provider discovery (workspace creation UI)
            requests.requestMatchers(api.matcher(HttpMethod.GET, "/workspaces/providers"))
                    .permitAll();
            requests.requestMatchers(PublicActivityReadRequestMatcher.MATCHER).permitAll();
            requests.requestMatchers(PublicUsageReadRequestMatcher.MATCHER).permitAll();
            // The web app's page and files (ADR 0100). permitAll, not ignoring, so they carry the security headers.
            requests.requestMatchers(WebAppRequests.MATCHER).permitAll();
            // A broken sign-in page is a fault too, so a reader need not be signed in to report one.
            requests.requestMatchers(api.matcher(HttpMethod.POST, "/browser-faults"))
                    .permitAll();
            // Registry/listing stays authenticated to avoid leaking tenant directory.
            requests.requestMatchers(
                            api.matcher(HttpMethod.GET, "/workspaces"), api.matcher(HttpMethod.GET, "/workspaces/"))
                    .authenticated();
            // Non-GET workspace operations still require authentication.
            requests.requestMatchers(api.matcher("/workspaces/**")).authenticated();
            // Public endpoints
            requests.requestMatchers(api.matcher(HttpMethod.GET, "/contributors"))
                    .permitAll();
            // User account management requires authentication
            requests.requestMatchers(api.matcher("/user/**")).authenticated();
            // Default: require authentication for all other endpoints
            requests.anyRequest().authenticated();
        });

        return http.build();
    }

    /**
     * View as user sent these headers (ADR 0164). A tab still open on it gets 400 before any other check, signed in or
     * not, so it never shows the administrator's own pages under another person's name.
     */
    private static final class RemovedUserViewFilter extends OncePerRequestFilter {
        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            if (request.getHeader("X-User-View-Workspace") != null
                    || request.getHeader("X-User-View-Account") != null) {
                var problem = ProblemDetail.forStatus(400);
                problem.setTitle("Removed request headers");
                problem.setDetail("Reload the page.");
                ProblemResponse.write(response, problem);
                return;
            }
            chain.doFilter(request, response);
        }
    }

    /**
     * An anonymous read gets no cookie, so neither the public read nor a file of the web app publishes a per-client SPA
     * CSRF cookie. The web app gets it from its first API response that passes the CSRF filter.
     */
    private static final class PublicActivityReadFilter extends OncePerRequestFilter {
        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            if (PublicActivityReadRequestMatcher.MATCHER.matches(request)
                    || PublicUsageReadRequestMatcher.MATCHER.matches(request)
                    || WebAppRequests.MATCHER.matches(request)) {
                CsrfFilter.skipRequest(request);
            }
            chain.doFilter(request, response);
        }
    }

    /**
     * Double-submit CSRF cookie repository. The token cookie is JS-readable (httpOnly=false) so the SPA
     * can echo it in the {@code X-XSRF-TOKEN} header. The {@code __Host-} name prefix forces the browser
     * to keep the cookie host-only + Secure + Path=/ (no Domain), so a sibling subdomain cannot "toss" a
     * forged {@code XSRF-TOKEN} cookie onto this host and defeat the double-submit check — matching the
     * un-tossable {@code __Host-} access cookie ({@link AuthProperties#DEFAULT_COOKIE_NAME}).
     */
    @Bean
    CookieCsrfTokenRepository csrfTokenRepository() {
        CookieCsrfTokenRepository repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        repository.setCookieName(AuthProperties.csrfCookieName(cookieSecure));
        repository.setCookieCustomizer(
                cookie -> cookie.secure(cookieSecure).path("/").sameSite("Lax"));
        return repository;
    }

    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

    /**
     * Single canonical matcher for the optional passwordless dev sign-in, shared by the authorize rule
     * and the CSRF predicate. This development-only bypass is absent in production.
     */
    static final RequestMatcher DEV_LOGIN_MATCHER = ApiPath.matchers().matcher(HttpMethod.POST, "/auth/dev-login");

    /** Installed-client discovery; public so a client can tell whether this instance lets it sign in. */
    static final RequestMatcher CLIENT_CONFIGURATION_MATCHER =
            ApiPath.matchers().matcher(HttpMethod.GET, "/auth/client/configuration");

    /**
     * The installed-client session endpoints, shared by the authorize rule and the CSRF predicate. CSRF
     * defends ambient cookie credentials; these endpoints act only on the secret the request body carries
     * and refuse the session cookie, so there is nothing for a forged request to ride.
     */
    static final RequestMatcher CLIENT_SESSION_MATCHER = new OrRequestMatcher(
            ApiPath.matchers().matcher(HttpMethod.POST, "/auth/client/token"),
            ApiPath.matchers().matcher(HttpMethod.POST, "/auth/client/refresh"),
            ApiPath.matchers().matcher(HttpMethod.POST, "/auth/client/logout"));

    /** The MCP authorization endpoint: a safe GET that only redirects. */
    static final RequestMatcher MCP_AUTHORIZE_MATCHER =
            ApiPath.matchers().matcher(HttpMethod.GET, "/mcp/oauth/authorize");

    /**
     * The MCP token endpoint acts only on the code or refresh secret in its form body, like the installed-client
     * session endpoints, so it is CSRF-exempt only when the request carries no session cookie.
     */
    static final RequestMatcher MCP_TOKEN_MATCHER = ApiPath.matchers().matcher(HttpMethod.POST, "/mcp/oauth/token");

    /** An installed client's dev sign-in (a safe GET ending in a handoff redirect); absent in production. */
    static final RequestMatcher DEV_CLIENT_LOGIN_MATCHER =
            ApiPath.matchers().matcher(HttpMethod.GET, "/auth/dev-login/client");

    // This capability only disables one subscription; RFC 8058 receivers have no session or CSRF token.
    static final RequestMatcher EMAIL_UNSUBSCRIBE_MATCHER =
            ApiPath.matchers().matcher(HttpMethod.POST, "/notifications/unsubscribe/{token}");

    /**
     * Unsafe requests require CSRF unless they use only bearer auth, only an installed-client session
     * secret, or an enabled dev sign-in. The webhook, OAuth callback and sign-in paths need no CSRF skip
     * here: the higher-precedence ingress and oauth2Login chains own them.
     */
    private boolean requiresCsrf(HttpServletRequest request) {
        if (EMAIL_UNSUBSCRIBE_MATCHER.matches(request) || SAFE_METHODS.contains(request.getMethod())) {
            return false;
        }
        // The resolver prefers cookies, so adding a bearer header must not bypass their CSRF check.
        String authorization = request.getHeader("Authorization");
        if (authorization != null && authorization.regionMatches(true, 0, "Bearer ", 0, 7) && !hasAuthCookie(request)) {
            return false;
        }
        if ((CLIENT_SESSION_MATCHER.matches(request) || MCP_TOKEN_MATCHER.matches(request))
                && !hasAuthCookie(request)) {
            return false;
        }
        if (devLoginEnabled && DEV_LOGIN_MATCHER.matches(request)) {
            return false;
        }
        return true;
    }

    private boolean hasAuthCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return false;
        }
        for (Cookie cookie : cookies) {
            if (authCookieName.equals(cookie.getName())
                    && cookie.getValue() != null
                    && !cookie.getValue().isBlank()) {
                return true;
            }
        }
        return false;
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        // Installed clients' origins come from the same registry entry as their callback, so the two
        // allowlists cannot drift apart. The registry exists in the server role only.
        List<String> clientOrigins = installedClients.stream()
                .flatMap(registry -> registry.origins().stream())
                .toList();
        configuration.setAllowedOrigins(Stream.concat(corsProperties.allowedOrigins().stream(), clientOrigins.stream())
                .distinct()
                .toList());
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS", "HEAD", "PATCH"));
        configuration.setAllowedHeaders(List.of(
                "Authorization",
                "Content-Type",
                "Accept",
                "X-Requested-With",
                "Origin",
                "X-XSRF-TOKEN",
                // A header not listed here never leaves the browser when the SPA runs on another origin, as in dev.
                // Every endpoint that hands out an ETag reads it back from If-Match (EntityTagPrecondition).
                HttpHeaders.IF_MATCH,
                // A scan or a review batch estimate that is sent again names its first request with this key.
                "Idempotency-Key"));
        // Retry-After tells the SPA how long a refused editor or sign-in call must wait; a browser hides it from
        // a cross-origin script unless it is listed.
        configuration.setExposedHeaders(
                List.of(RequestReference.HEADER, ConversationScopeEpoch.HEADER, HttpHeaders.RETRY_AFTER));
        configuration.setAllowCredentials(true);
        configuration.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}
