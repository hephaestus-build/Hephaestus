package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.principal.HostScope;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.OAuthLoginPaths;
import de.tum.cit.aet.hephaestus.accounts.signin.ratelimit.AuthRateLimitFilter;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import jakarta.servlet.http.Cookie;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestRedirectFilter;
import org.springframework.security.oauth2.client.web.OAuth2LoginAuthenticationFilter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

class SecurityFilterChainRuntimeIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private List<SecurityFilterChain> filterChains;

    @Autowired
    @Qualifier("hostSecurityFilterChain")
    private SecurityFilterChain hostChain;

    @Autowired
    private AuthProperties authProperties;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlers;

    @Test
    void shouldRejectEveryAnonymousHandlerOutsideTheExplicitAllowlist() {
        var anonymous = new AnonymousAuthenticationToken(
                "test", "anonymous", List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS")));
        List<String> violations = new ArrayList<>();
        handlers.getHandlerMethods().forEach((mapping, handler) -> {
            if (!handler.getBeanType().getPackageName().startsWith("de.tum.cit.aet.hephaestus")) return;
            var name = handler.getBeanType().getSimpleName() + "."
                    + handler.getMethod().getName();
            var methods = mapping.getMethodsCondition().getMethods();
            if (methods.isEmpty()) methods = Set.of(RequestMethod.GET, RequestMethod.HEAD, RequestMethod.POST);
            else if (methods.contains(RequestMethod.GET)) {
                methods = new HashSet<>(methods);
                methods.add(RequestMethod.HEAD);
            }
            for (String pattern : mapping.getPatternValues()) {
                for (RequestMethod method : methods) {
                    if (method == RequestMethod.OPTIONS) continue;
                    String path = pattern.replaceAll("\\{[^}]+}", "anonymous-probe");
                    if (allows(method, path, anonymous) && !AnonymousEndpointAllowlist.HANDLERS.contains(name)) {
                        violations.add(method + " " + pattern + " -> " + name);
                    }
                }
            }
        });
        assertThat(violations).isEmpty();
    }

    // Independent of the chain so a new exemption must also be justified here.
    private static final Set<String> HOST_WITHOUT_TOKEN = Set.of(
            // The editor has no session when it asks to pair.
            "POST /api/host/pairings",
            // Member approval and the PKCE verifier authorize redemption.
            "POST /api/host/pairings/{pairingId}/session",
            // The refresh secret renews a session even after the access token expires.
            "POST /api/host/session/refresh",
            // The refresh secret identifies and ends the session.
            "POST /api/host/session/logout");

    @Test
    void shouldRequireExactlyOneScopeOnEveryHostRouteExceptPairingAndSessionManagement() {
        var unscoped = new PreAuthenticatedAuthenticationToken("host", null, List.of());
        var exempt = new HashSet<String>();
        var scoped = new HashSet<String>();
        for (var mapping : handlers.getHandlerMethods().keySet()) {
            for (String pattern : mapping.getPatternValues()) {
                if (!pattern.matches("/api/(workspaces/[^/]+/)?host(/.*)?")) continue;
                var methods = new HashSet<>(mapping.getMethodsCondition().getMethods());
                assertThat(methods).as(pattern).isNotEmpty();
                if (methods.contains(RequestMethod.GET)) methods.add(RequestMethod.HEAD);
                String path = pattern.replaceAll("\\{[^}]+}", "scope-probe");
                for (var method : methods) {
                    String route = method + " " + pattern;
                    if (HOST_WITHOUT_TOKEN.contains(route)) {
                        exempt.add(route);
                        assertThat(allows(method, path, unscoped)).as(route).isTrue();
                        continue;
                    }
                    scoped.add(route);
                    assertThat(allows(method, path, unscoped)).as(route).isFalse();
                    var grants = new HashSet<HostScope>();
                    for (var scope : HostScope.values()) {
                        var token = new PreAuthenticatedAuthenticationToken(
                                "host", null, List.of(new SimpleGrantedAuthority("SCOPE_" + scope.value())));
                        boolean allowed = allows(method, path, token);
                        if (method == RequestMethod.HEAD) {
                            assertThat(allowed).as(route).isEqualTo(allows(RequestMethod.GET, path, token));
                        }
                        if (allowed) grants.add(scope);
                    }
                    assertThat(grants).as(route).hasSize(1);
                }
            }
        }
        assertThat(exempt).containsExactlyInAnyOrderElementsOf(HOST_WITHOUT_TOKEN);
        assertThat(scoped)
                .contains("GET /api/host/workspaces", "HEAD /api/host/workspaces")
                .anyMatch(route -> route.startsWith("POST /api/workspaces/"));
    }

    /**
     * The authorization rules of the host API, written out: also a path that no controller serves yet, so a later route
     * never starts open.
     */
    @Test
    void shouldAdmitOnlyTheListedCallersToEachPathOfTheHostApi() {
        String submit = HostScope.SUBMIT.value();
        String readFeedback = HostScope.READ_FEEDBACK.value();
        Map<String, Authentication> callers = Map.of(
                "anonymous",
                new AnonymousAuthenticationToken(
                        "test", "anonymous", List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS"))),
                "no scope",
                new PreAuthenticatedAuthenticationToken("host", null, List.of()),
                submit,
                new PreAuthenticatedAuthenticationToken(
                        "host", null, List.of(new SimpleGrantedAuthority("SCOPE_" + submit))),
                readFeedback,
                new PreAuthenticatedAuthenticationToken(
                        "host", null, List.of(new SimpleGrantedAuthority("SCOPE_" + readFeedback))));
        String workspace = "/api/workspaces/probe/host";
        String board = workspace + "/boards/probe";
        String evidence = board + "/reviews/probe/checks/probe/evidence/0";
        Map<String, Set<String>> listed = Map.ofEntries(
                Map.entry("POST /api/host/pairings", callers.keySet()),
                Map.entry("POST /api/host/pairings/probe/session", callers.keySet()),
                Map.entry("POST /api/host/session/refresh", callers.keySet()),
                Map.entry("POST /api/host/session/logout", callers.keySet()),
                Map.entry("GET /api/host/workspaces", Set.of(submit)),
                Map.entry("HEAD /api/host/workspaces", Set.of(submit)),
                Map.entry("DELETE /api/host/captures/probe", Set.of(submit)),
                Map.entry("GET " + workspace + "/workflows", Set.of(submit)),
                Map.entry("HEAD " + workspace + "/workflows", Set.of(submit)),
                Map.entry("POST " + workspace + "/previews", Set.of(submit)),
                Map.entry("POST " + workspace + "/submissions", Set.of(submit)),
                Map.entry("POST " + workspace + "/reviews", Set.of(submit)),
                Map.entry("GET " + board + "/reviews", Set.of(readFeedback)),
                Map.entry("HEAD " + board + "/reviews", Set.of(readFeedback)),
                Map.entry("GET " + board + "/reviews/probe", Set.of(readFeedback)),
                Map.entry("HEAD " + board + "/reviews/probe", Set.of(readFeedback)),
                Map.entry("GET " + evidence, Set.of(readFeedback)),
                Map.entry("HEAD " + evidence, Set.of(readFeedback)));
        var admitted = new HashMap<String, Set<String>>();
        for (String path : List.of(
                "/api/host",
                "/api/host/pairings",
                "/api/host/pairings/probe",
                "/api/host/pairings/probe/session",
                "/api/host/pairings/probe/session/unlisted",
                "/api/host/session",
                "/api/host/session/refresh",
                "/api/host/session/logout",
                "/api/host/session/unlisted",
                "/api/host/workspaces",
                "/api/host/workspaces/probe",
                "/api/host/captures",
                "/api/host/captures/probe",
                "/api/host/captures/probe/unlisted",
                "/api/host/unlisted",
                workspace,
                workspace + "/workflows",
                workspace + "/workflows/probe",
                workspace + "/previews",
                workspace + "/submissions",
                workspace + "/reviews",
                workspace + "/reviews/probe",
                workspace + "/boards",
                workspace + "/unlisted",
                board,
                board + "/reviews",
                board + "/reviews/probe",
                board + "/reviews/probe/unlisted",
                evidence,
                evidence + "/unlisted",
                board + "/unlisted")) {
            for (var method : RequestMethod.values()) {
                assertThat(chainOf(request(method, path)))
                        .as("%s %s", method, path)
                        .isSameAs(hostChain);
                callers.forEach((caller, token) -> {
                    if (allows(method, path, token)) {
                        admitted.computeIfAbsent(method + " " + path, route -> new HashSet<>())
                                .add(caller);
                    }
                });
            }
        }
        assertThat(admitted).isEqualTo(listed);
    }

    @Test
    void shouldHoldTheRateLimitFilterOnEveryChainThatServesADeclaredBudget() {
        var unlimited = new ArrayList<String>();
        var checked = new HashSet<String>();
        handlers.getHandlerMethods().forEach((mapping, handler) -> {
            if (!handler.hasMethodAnnotation(RateLimited.class)) return;
            for (String pattern : mapping.getPatternValues()) {
                String path = pattern.replaceAll("\\{[^}]+}", "budget-probe");
                for (RequestMethod method : mapping.getMethodsCondition().getMethods()) {
                    checked.add(pattern);
                    if (chainOf(request(method, path)).getFilters().stream()
                            .noneMatch(AuthRateLimitFilter.class::isInstance)) {
                        unlimited.add(method + " " + pattern);
                    }
                }
            }
        });
        assertThat(unlimited).isEmpty();
        assertThat(checked).contains("/api/oauth/callback/{kind}", "/api/host/pairings", "/api/auth/login");
    }

    @Test
    void shouldLimitASignInBeforeAFilterAnswersIt() {
        var filters = chainOf(request(RequestMethod.GET, OAuthLoginPaths.AUTHORIZATION + "/github"))
                .getFilters();
        assertThat(chainOf(request(RequestMethod.GET, OAuthLoginPaths.CALLBACK + "/github"))
                        .getFilters())
                .isEqualTo(filters);

        assertThat(filters.stream()
                        .filter(filter -> filter instanceof AuthRateLimitFilter
                                || filter instanceof OAuth2AuthorizationRequestRedirectFilter
                                || filter instanceof OAuth2LoginAuthenticationFilter)
                        .map(Object::getClass))
                .containsExactly(
                        AuthRateLimitFilter.class,
                        OAuth2AuthorizationRequestRedirectFilter.class,
                        OAuth2LoginAuthenticationFilter.class);
    }

    private static MockHttpServletRequest request(RequestMethod method, String path) {
        var request = new MockHttpServletRequest(method.name(), path);
        request.setServletPath(path);
        return request;
    }

    private SecurityFilterChain chainOf(MockHttpServletRequest request) {
        return filterChains.stream()
                .filter(chain -> chain.matches(request))
                .findFirst()
                .orElseThrow();
    }

    private boolean allows(RequestMethod method, String path, Authentication token) {
        var request = request(method, path);
        var authorization = chainOf(request).getFilters().stream()
                .filter(AuthorizationFilter.class::isInstance)
                .map(AuthorizationFilter.class::cast)
                .findFirst()
                .orElseThrow();
        var result = authorization.getAuthorizationManager().authorize(() -> token, request);
        return result == null || result.isGranted();
    }

    @Test
    @UnboundEntryPoint
    void csrfFilterGuardsOnlyTheCookieAppChain() throws Exception {
        assertThat(filterChains).isNotEmpty();
        // Only the app resource-server chain authenticates browser cookies. Worker/webhook and
        // OAuth login chains use their own authentication and must not require a CSRF cookie. The MCP
        // chain authenticates bearer headers only, so a browser cannot carry its cookie into a tool call.
        for (SecurityFilterChain chain : filterChains) {
            boolean hasCsrf = chain.getFilters().stream().anyMatch(CsrfFilter.class::isInstance);
            assertThat(hasCsrf)
                    .as("only the cookie-authenticated resource-server chain may carry a CsrfFilter: %s", chain)
                    .isEqualTo(readsTheSessionCookie(chain));
        }
        // Guard against an accidental global CSRF disable: the cookie app chain must still enforce it.
        assertThat(filterChains)
                .as("the cookie app chain must enforce CSRF")
                .anyMatch(chain -> chain.getFilters().stream().anyMatch(CsrfFilter.class::isInstance));
    }

    /**
     * Whether the chain's bearer authentication acts on a request that carries only a session cookie: it either
     * rejects the request or authenticates it. The test decoder accepts any token, so both count.
     */
    private boolean readsTheSessionCookie(SecurityFilterChain chain) throws Exception {
        var bearer = chain.getFilters().stream()
                .filter(BearerTokenAuthenticationFilter.class::isInstance)
                .findFirst();
        if (bearer.isEmpty()) return false;
        var request = new MockHttpServletRequest("GET", "/api/csrf-probe");
        request.setCookies(new Cookie(authProperties.cookieName(), "not-a-token"));
        var continued = new AtomicBoolean();
        var authenticated = new AtomicBoolean();
        try {
            // An earlier filter of the server binds the organization of the host.
            fixtureSql.first().bind().call(() -> {
                bearer.get().doFilter(request, new MockHttpServletResponse(), (ignoredRequest, ignoredResponse) -> {
                    continued.set(true);
                    authenticated.set(SecurityContextHolder.getContext().getAuthentication() != null);
                });
                return null;
            });
        } finally {
            SecurityContextHolder.clearContext();
        }
        return !continued.get() || authenticated.get();
    }

    @Test
    void authRateLimitFilterIsInstalledOnASecurityChain() {
        assertThat(filterChains)
                .as("at least one security chain must install AuthRateLimitFilter")
                .anyMatch(chain -> chain.getFilters().stream().anyMatch(AuthRateLimitFilter.class::isInstance));
        for (var chain : filterChains) {
            var filters = chain.getFilters();
            int authentication = IntStream.range(0, filters.size())
                    .filter(index -> filters.get(index) instanceof BearerTokenAuthenticationFilter)
                    .findFirst()
                    .orElse(-1);
            if (authentication < 0) continue;
            int limiter = IntStream.range(0, filters.size())
                    .filter(index -> filters.get(index) instanceof AuthRateLimitFilter)
                    .findFirst()
                    .orElseThrow();
            assertThat(limiter)
                    .as("authentication precedes the anonymous-only budget")
                    .isGreaterThan(authentication);
        }
    }
}
