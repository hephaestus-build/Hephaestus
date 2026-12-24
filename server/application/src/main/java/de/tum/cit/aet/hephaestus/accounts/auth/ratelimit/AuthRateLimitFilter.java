package de.tum.cit.aet.hephaestus.accounts.auth.ratelimit;

import de.tum.cit.aet.hephaestus.accounts.auth.metrics.AuthMetrics;
import de.tum.cit.aet.hephaestus.accounts.auth.web.AccountPrincipal;
import de.tum.cit.aet.hephaestus.accounts.auth.web.PublicActivityReadRequestMatcher;
import de.tum.cit.aet.hephaestus.accounts.auth.web.PublicUsageReadRequestMatcher;
import de.tum.cit.aet.hephaestus.platform.security.HostAddresses;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import de.tum.cit.aet.hephaestus.platform.web.RequestReference;
import io.github.bucket4j.ConsumptionProbe;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.Inet6Address;
import java.net.URI;
import java.util.HexFormat;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

/**
 * Token-bucket rate limiter for sensitive and resource-intensive endpoints. Sits on the
 * resource-server chain (covers {@code /auth/refresh},
 * {@code DELETE /user}) and the oauth2Login chain (covers {@code GET /oauth2/authorization/*}); registered after
 * authentication so the account principal is resolvable from the {@link SecurityContextHolder}.
 *
 * <p>On breach the response is HTTP 429 with an RFC 9457 {@code application/problem+json} body and a
 * {@code Retry-After} header (seconds until the bucket next has a token). Requests that match no
 * configured limit pass through untouched — in particular the webhook paths, which live on a different
 * chain and are additionally guarded here defensively.
 *
 * <p>Which endpoints are limited and how each is keyed is encoded by the {@link Endpoint} enum
 * (namespace + account-vs-IP scope) and applied in {@link #resolveBucketKey}. The namespace prefix
 * guarantees two endpoints never share a bucket even for the same principal; account-scoped limits
 * fall back to the client IP when the request reaches the filter unauthenticated.
 */
public class AuthRateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(AuthRateLimitFilter.class);

    private final AuthRateLimitProperties properties;
    private final BucketResolver bucketResolver;
    private final ObjectMapper objectMapper;
    private final AuthMetrics metrics;

    public AuthRateLimitFilter(
            AuthRateLimitProperties properties,
            BucketResolver bucketResolver,
            ObjectMapper objectMapper,
            AuthMetrics metrics) {
        this.properties = properties;
        this.bucketResolver = bucketResolver;
        this.objectMapper = objectMapper;
        this.metrics = metrics;
    }

    /** Identifies which configured limit (if any) applies to a request, and how to key it. */
    private enum Endpoint {
        PASSKEY("passkey", true, false),
        OAUTH_AUTHORIZATION("oauth-authz", false, true),
        REFRESH("refresh", true, true),
        // Installed-client token, refresh and logout: body-authenticated by design, so keyed by IP.
        CLIENT_SESSION("client-session", false, true),
        // An editor host's redemption, refresh and logout, in its own bucket: a host polls its redemption, which must
        // not spend the budget of the other clients. Like the pairing limits, it refuses when the store cannot answer.
        HOST_SESSION("host-session", false, false, true, true),
        DELETE_USER("delete-user", true, true),
        // GDPR Art. 20 export: cap POST /user/exports (the async assembly). Account-scoped (JWT sub)
        // with IP fallback — the route requires isAuthenticated(), so sub is normally present.
        EXPORT("export", true, false),
        CONVERSATION_TURNS("conversation-turns", true, false),
        REVIEW_REQUEST("review-request", true, false),
        SYNC_TRIGGER("sync-trigger", true, false),
        // Checks a token that the caller gives, or lists its groups or projects: each call is a request to GitLab.
        GITLAB_TOKEN_VALIDATION("gitlab-token-validation", true, false),
        // Workspace MCP endpoint calls, keyed by the account that approved the client (ADR 0110).
        MCP_CALL("mcp-call", true, false),
        PUBLIC_ACTIVITY("public-activity", false, false),
        // The public usage page: anonymous, keyed by IP, with its own bucket so it cannot drain public activity.
        PUBLIC_USAGE("public-usage", false, false),
        // What a browser measured or met: losing a report costs less than refusing it with a 503. Anyone
        // can send one, so a refusal is counted, never logged: a log line per refusal is the flood itself.
        BROWSER_REPORTS("browser-reports", true, true, false),
        // An editor host's pairing request: no credential yet, so keyed by the address (ADR 0166 rule 8). Both pairing
        // limits refuse when the store cannot answer: a request that passed unchecked could guess codes.
        HOST_PAIRING("host-pairing", false, false, true, true),
        // A member's pairing page: the read, the approval and the refusal of a pairing request.
        HOST_CODE_ENTRY("host-code-entry", true, false, true, true),
        // An editor host's previews and submissions of work, keyed by the session's account (ADR 0175).
        HOST_SUBMISSION("host-submission", true, false),
        // An editor host's reads of a review and of its team's items, which a plugin polls while the review runs.
        HOST_REVIEW_READ("host-review-read", true, false);

        private final String namespace;
        /** Whether the limit keys by account (with IP fallback) vs. always by IP. */
        private final boolean accountScoped;

        private final boolean failOpen;

        private final boolean logsRefusal;

        /** Whether an IPv6 client is keyed by its /64, which one host usually holds whole. */
        private final boolean ipv6ByNetwork;

        Endpoint(String namespace, boolean accountScoped, boolean failOpen) {
            this(namespace, accountScoped, failOpen, true);
        }

        Endpoint(String namespace, boolean accountScoped, boolean failOpen, boolean logsRefusal) {
            this(namespace, accountScoped, failOpen, logsRefusal, false);
        }

        Endpoint(
                String namespace, boolean accountScoped, boolean failOpen, boolean logsRefusal, boolean ipv6ByNetwork) {
            this.namespace = namespace;
            this.accountScoped = accountScoped;
            this.failOpen = failOpen;
            this.logsRefusal = logsRefusal;
            this.ipv6ByNetwork = ipv6ByNetwork;
        }
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!properties.enabled()) {
            chain.doFilter(request, response);
            return;
        }

        Endpoint endpoint = match(request);
        if (endpoint == null) {
            chain.doFilter(request, response);
            return;
        }

        AuthRateLimitProperties.Limit limit = limitFor(endpoint);
        String key = resolveBucketKey(endpoint, request);
        ConsumptionProbe probe = bucketResolver.tryConsume(key, limit.bucketConfiguration(), e -> {
            metrics.recordRateLimitBackendError();
            log.warn("Rate limit backend error: endpoint={}", endpoint, e);
        });
        if (probe == null) {
            if (endpoint.failOpen) {
                chain.doFilter(request, response);
            } else {
                writeServiceUnavailable(request, response);
            }
            return;
        }

        if (probe.isConsumed()) {
            chain.doFilter(request, response);
            return;
        }

        long retryAfterSeconds = RateLimitResponse.retryAfterSeconds(probe);
        // The bucket key names the account or client IP, so the log carries only the endpoint.
        if (endpoint.logsRefusal) {
            log.warn("Rate limit exceeded: endpoint={} retryAfterSeconds={}", endpoint, retryAfterSeconds);
        }
        // Tag by bucket namespace — bounded, no PII.
        metrics.recordRateLimitBlocked(endpoint.namespace);
        RateLimitResponse.writeTooManyRequests(request, response, retryAfterSeconds, objectMapper);
    }

    /**
     * Maps {@code (method, path)} to the configured limit, or {@code null} if none applies. Only API paths carry a
     * limit here; webhook and actuator paths are excluded (defence in depth — they live on another chain).
     */
    @Nullable
    private static Endpoint match(HttpServletRequest request) {
        String servletPath = request.getServletPath();
        if (servletPath == null || servletPath.isEmpty()) {
            servletPath = request.getRequestURI();
        }
        if (!servletPath.startsWith(ApiPath.PREFIX + "/")) {
            return null;
        }
        String path = servletPath.substring(ApiPath.PREFIX.length());
        String method = request.getMethod();
        if (!"GET".equals(method) && path.startsWith("/user/passkeys")) {
            return Endpoint.PASSKEY;
        }
        if (PublicActivityReadRequestMatcher.MATCHER.matches(request)) {
            Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication != null
                    && authentication.isAuthenticated()
                    && !(authentication instanceof AnonymousAuthenticationToken)) return null;
            return Endpoint.PUBLIC_ACTIVITY;
        }
        if (PublicUsageReadRequestMatcher.MATCHER.matches(request)) {
            return Endpoint.PUBLIC_USAGE;
        }
        // The MCP authorization endpoint and its consent decisions start a sign-in for a client, and they
        // fetch the client's metadata document, so they share the sign-in budget.
        if (("GET".equals(method) && (path.startsWith("/oauth2/authorization/") || path.equals("/mcp/oauth/authorize")))
                || (("PUT".equals(method) || "DELETE".equals(method)) && path.startsWith("/mcp/oauth/requests/"))) {
            return Endpoint.OAUTH_AUTHORIZATION;
        }
        if ("POST".equals(method) && path.equals("/auth/refresh")) {
            return Endpoint.REFRESH;
        }
        if ("POST".equals(method)
                && (path.equals("/auth/client/token")
                        || path.equals("/mcp/oauth/token")
                        || path.equals("/auth/client/refresh")
                        || path.equals("/auth/client/logout"))) {
            return Endpoint.CLIENT_SESSION;
        }
        if ("POST".equals(method)
                && (path.matches("/host/pairings/[^/]+/session")
                        || path.equals("/host/session/refresh")
                        || path.equals("/host/session/logout"))) {
            return Endpoint.HOST_SESSION;
        }
        if ("DELETE".equals(method) && path.equals("/user")) {
            return Endpoint.DELETE_USER;
        }
        // GDPR export: cap ONLY the POST that starts an async full-bundle assembly (the expensive,
        // storage-amplifying op). The download is a cheap ownership+READY-gated blob read — rate-limiting
        // it with the same budget would penalise legitimate polling.
        if ("POST".equals(method) && path.equals("/user/exports")) {
            return Endpoint.EXPORT;
        }
        // The download of a delivered access request reads every person-data store at each call.
        if ("GET".equals(method) && path.matches("/user/person-data-deliveries/[^/]+/download")) {
            return Endpoint.EXPORT;
        }
        if ("POST".equals(method) && path.matches("/workspaces/[^/]+/conversation/turns")) {
            return Endpoint.CONVERSATION_TURNS;
        }
        // An editor host's review request spends the same budget of the account as a personal one from the app. They
        // share one bucket only while the app token's subject is the account id, which the host session's key uses.
        if ("POST".equals(method)
                && (path.matches("/workspaces/[^/]+/practices/review-requests")
                        || path.matches("/workspaces/[^/]+/host/(teams/[^/]+/)?reviews"))) {
            return Endpoint.REVIEW_REQUEST;
        }
        if ("POST".equals(method) && path.matches("/workspaces/[^/]+/mcp")) {
            return Endpoint.MCP_CALL;
        }
        if ("POST".equals(method) && path.matches("/workspaces/[^/]+/connections/[^/]+/sync/jobs")) {
            return Endpoint.SYNC_TRIGGER;
        }
        if ("POST".equals(method)
                && (path.equals("/workspaces/gitlab/token-validation")
                        || path.equals("/workspaces/gitlab/groups")
                        || path.equals("/workspaces/gitlab/projects"))) {
            return Endpoint.GITLAB_TOKEN_VALIDATION;
        }
        if ("POST".equals(method) && path.equals("/host/pairings")) {
            return Endpoint.HOST_PAIRING;
        }
        if ((("GET".equals(method) || "HEAD".equals(method)) && path.matches("/user/host-pairings/[^/]+"))
                || ("POST".equals(method)
                        && (path.matches("/user/host-pairings/[^/]+/refusal")
                                || path.matches("/user/host-pairings/[^/]+/approval")))) {
            return Endpoint.HOST_CODE_ENTRY;
        }
        if ("POST".equals(method) && path.matches("/workspaces/[^/]+/host/(teams/[^/]+/)?(previews|submissions)")) {
            return Endpoint.HOST_SUBMISSION;
        }
        // A plugin polls a review and its team's items, and asks its teams in turn for the latest review of a source,
        // each with the account's own budget of host reads.
        if (("GET".equals(method) || "HEAD".equals(method))
                && (path.matches("/workspaces/[^/]+/host/teams/[^/]+(/reviews/[^/]+|/latest-review)?")
                        || path.matches("/workspaces/[^/]+/host/(reviews/[^/]+|latest-review|practices)"))) {
            return Endpoint.HOST_REVIEW_READ;
        }
        if ("POST".equals(method) && (path.equals("/web-vitals") || path.equals("/browser-faults"))) {
            return Endpoint.BROWSER_REPORTS;
        }
        return null;
    }

    private AuthRateLimitProperties.Limit limitFor(Endpoint endpoint) {
        return switch (endpoint) {
            case PASSKEY -> properties.oauthAuthorization();
            case OAUTH_AUTHORIZATION -> properties.oauthAuthorization();
            case REFRESH -> properties.refresh();
            case CLIENT_SESSION -> properties.clientSession();
            case DELETE_USER -> properties.deleteUser();
            case EXPORT -> properties.export();
            case CONVERSATION_TURNS -> properties.conversationTurns();
            case REVIEW_REQUEST -> properties.reviewRequest();
            case SYNC_TRIGGER -> properties.syncTrigger();
            case GITLAB_TOKEN_VALIDATION -> properties.gitlabTokenValidation();
            case MCP_CALL -> properties.mcpCall();
            case PUBLIC_ACTIVITY -> properties.publicActivity();
            case PUBLIC_USAGE -> properties.publicUsage();
            case BROWSER_REPORTS -> properties.browserReports();
            case HOST_PAIRING -> properties.hostPairing();
            case HOST_CODE_ENTRY -> properties.hostCodeEntry();
            case HOST_SESSION -> properties.hostSession();
            case HOST_SUBMISSION -> properties.hostSubmission();
            case HOST_REVIEW_READ -> properties.hostReviewRead();
        };
    }

    /**
     * Derives the bucket key. Account-scoped endpoints prefer the JWT {@code sub}; when the principal
     * is absent (request reached the filter before/without authentication) they fall back to the
     * client IP so an unauthenticated flood is still capped. The namespace prefix guarantees two
     * endpoints never share a bucket even for the same principal.
     */
    private String resolveBucketKey(Endpoint endpoint, HttpServletRequest request) {
        if (endpoint.accountScoped) {
            Optional<String> sub = currentSubject();
            if (sub.isPresent()) {
                return endpoint.namespace + ":acct:" + sub.get();
            }
        }
        String clientIp = clientIp(request);
        return endpoint.namespace + ":ip:" + (endpoint.ipv6ByNetwork ? network(clientIp) : clientIp);
    }

    private static Optional<String> currentSubject() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof JwtAuthenticationToken token) {
            Jwt jwt = token.getToken();
            return Optional.ofNullable(jwt.getSubject());
        }
        // An editor host's session names its account as a JWT subject does, so one account has one budget.
        if (auth != null && auth.getPrincipal() instanceof AccountPrincipal account) {
            return Optional.of(Long.toString(account.accountId()));
        }
        return Optional.empty();
    }

    /**
     * Client IP for IP-keyed buckets, from {@code getRemoteAddr()} only — never a bespoke X-Forwarded-For
     * parse. In prod Tomcat's {@code RemoteIpValve} ({@code forward-headers-strategy: native}, trust pinned
     * by {@code ProxyTrustGuard}) has already validated XFF and rewritten {@code getRemoteAddr()} to the
     * unforgeable client address; a second parse would double-count hops or key off a spoofable entry. In
     * dev it is the direct socket peer. The container is the single source of truth for proxy trust.
     */
    String clientIp(HttpServletRequest request) {
        String remote = request.getRemoteAddr();
        return remote != null ? remote : "unknown";
    }

    /** An IPv6 address as its /64; any other address as it is. */
    static String network(String clientIp) {
        return HostAddresses.literal(clientIp)
                .filter(Inet6Address.class::isInstance)
                .map(address -> HexFormat.of().formatHex(address.getAddress(), 0, 8) + "::/64")
                .orElse(clientIp);
    }

    private void writeServiceUnavailable(HttpServletRequest request, HttpServletResponse response) throws IOException {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.SERVICE_UNAVAILABLE, "We could not check the request rate. Try again in a moment.");
        problem.setTitle("Service Unavailable");
        problem.setInstance(URI.create(request.getRequestURI()));
        response.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write(objectMapper.writeValueAsString(RequestReference.name(problem, response)));
    }
}
