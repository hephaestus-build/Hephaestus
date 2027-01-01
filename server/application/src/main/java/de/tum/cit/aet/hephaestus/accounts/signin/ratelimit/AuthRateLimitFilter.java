package de.tum.cit.aet.hephaestus.accounts.signin.ratelimit;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.principal.AccountPrincipal;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.OAuthLoginPaths;
import de.tum.cit.aet.hephaestus.accounts.signin.metrics.AuthMetrics;
import de.tum.cit.aet.hephaestus.platform.security.HostAddresses;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import de.tum.cit.aet.hephaestus.platform.web.RequestReference;
import de.tum.cit.aet.hephaestus.platform.web.RequestRoutes;
import de.tum.cit.aet.hephaestus.platform.web.ratelimit.BucketLimit;
import de.tum.cit.aet.hephaestus.platform.web.ratelimit.BucketResolver;
import de.tum.cit.aet.hephaestus.platform.web.ratelimit.RateLimitResponse;
import io.github.bucket4j.ConsumptionProbe;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.Inet6Address;
import java.net.URI;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.method.HandlerMethod;
import tools.jackson.databind.ObjectMapper;

/**
 * Charges each request to the {@link RateLimit budget} that its operation declares with {@link RateLimited}. A controller
 * method that declares none is not limited. Every security chain that serves a declared operation holds this filter after
 * its authentication, so the account is known from the {@link SecurityContextHolder}, and before its authorization. The
 * sign-in chain holds it before the filters that answer the start of a sign-in and the return from the provider.
 *
 * <p>On breach the response is HTTP 429 with an RFC 9457 {@code application/problem+json} body and a
 * {@code Retry-After} header (seconds until the bucket next has a token).
 */
public class AuthRateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(AuthRateLimitFilter.class);

    /** The routes that Spring Security and the MCP transport answer: no controller method can declare their budget. */
    private static final Map<RequestMatcher, RateLimit> WITHOUT_CONTROLLER = Map.of(
            PathPatternRequestMatcher.withDefaults().matcher(OAuthLoginPaths.AUTHORIZATION + "/*"),
            RateLimit.OPEN_REQUEST,
            PathPatternRequestMatcher.withDefaults().matcher(OAuthLoginPaths.CALLBACK + "/*"),
            RateLimit.OPEN_REQUEST,
            ApiPath.matchers().matcher(HttpMethod.POST, "/workspaces/*/mcp"),
            RateLimit.MCP_CALL);

    private final AuthRateLimitProperties properties;
    private final BucketResolver bucketResolver;
    private final RequestRoutes routes;
    private final ObjectMapper objectMapper;
    private final AuthMetrics metrics;

    public AuthRateLimitFilter(
            AuthRateLimitProperties properties,
            BucketResolver bucketResolver,
            RequestRoutes routes,
            ObjectMapper objectMapper,
            AuthMetrics metrics) {
        this.properties = properties;
        this.bucketResolver = bucketResolver;
        this.routes = routes;
        this.objectMapper = objectMapper;
        this.metrics = metrics;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!properties.enabled()) {
            chain.doFilter(request, response);
            return;
        }

        RateLimit budget = budgetOf(request);
        if (budget == null) {
            chain.doFilter(request, response);
            return;
        }

        String key = bucketKey(budget, payer(budget.key(), request));
        ConsumptionProbe probe = bucketResolver.tryConsume(key, limitOf(budget).bucketConfiguration(), e -> {
            metrics.recordRateLimitBackendError();
            log.warn("Rate limit backend error: endpoint={}", budget, e);
        });
        if (probe == null) {
            switch (budget.outage()) {
                case ALLOW -> chain.doFilter(request, response);
                case REFUSE -> writeServiceUnavailable(request, response);
            }
            return;
        }

        if (probe.isConsumed()) {
            chain.doFilter(request, response);
            return;
        }

        long retryAfterSeconds = RateLimitResponse.retryAfterSeconds(probe);
        // The bucket key names the account or client IP, so the log carries only the endpoint.
        if (budget.refusal() == RateLimit.Refusal.LOGGED) {
            log.warn("Rate limit exceeded: endpoint={} retryAfterSeconds={}", budget, retryAfterSeconds);
        }
        // Tag by bucket name — bounded, no PII.
        metrics.recordRateLimitBlocked(budget.bucket());
        RateLimitResponse.writeTooManyRequests(request, response, retryAfterSeconds, objectMapper);
    }

    /** The budget that the request's operation declares, or null when it declares none. */
    private @Nullable RateLimit budgetOf(HttpServletRequest request) {
        HandlerMethod operation = routes.find(request);
        if (operation != null) {
            RateLimited declared = operation.getMethodAnnotation(RateLimited.class);
            return declared == null ? null : declared.value();
        }
        return WITHOUT_CONTROLLER.entrySet().stream()
                .filter(route -> route.getKey().matches(request))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse(null);
    }

    private BucketLimit limitOf(RateLimit budget) {
        return switch (budget) {
            case PASSKEY, OAUTH_AUTHORIZATION -> properties.oauthAuthorization();
            case REFRESH -> properties.refresh();
            case CLIENT_SESSION -> properties.clientSession();
            case DELETE_USER -> properties.deleteUser();
            case EXPORT -> properties.export();
            case CONVERSATION_TURNS -> properties.conversationTurns();
            case REVIEW_REQUEST -> properties.reviewRequest();
            case SYNC_TRIGGER -> properties.syncTrigger();
            case GITLAB_TOKEN_VALIDATION -> properties.gitlabTokenValidation();
            case MCP_CALL -> properties.mcpCall();
            case PUBLIC_USAGE -> properties.publicUsage();
            case BROWSER_REPORTS -> properties.browserReports();
            case HOST_PAIRING -> properties.hostPairing();
            case HOST_CODE_ENTRY -> properties.hostCodeEntry();
            case HOST_SESSION -> properties.hostSession();
            case HOST_SUBMISSION -> properties.hostSubmission();
            case HOST_REVIEW_READ -> properties.hostReviewRead();
            case PASSKEY_SIGN_IN, OPEN_REQUEST -> properties.openRequest();
            case WORK_READ -> properties.workRead();
            case PROVIDER_CALL -> properties.providerCall();
            case MODEL_CHECK -> properties.modelCheck();
            case START_WORK -> properties.startWork();
            case FILE_EXPORT -> properties.fileExport();
        };
    }

    /** The bucket of an account. The export and the erasure of the person find it by its end, whatever comes before. */
    public static String accountKey(RateLimit budget, String subject) {
        return bucketKey(budget, accountPayer(subject));
    }

    private static String bucketKey(RateLimit budget, String payer) {
        String scope = OrganizationContext.current()
                .map(org -> "org:" + org.id() + ":")
                .orElse("");
        return scope + budget.bucket() + ":" + payer;
    }

    private static String accountPayer(String subject) {
        return "acct:" + subject;
    }

    /**
     * Who spends the budget. An account budget falls back to the client address when the request carries no account, so
     * a flood without a sign-in is still capped.
     */
    private String payer(RateLimit.Key key, HttpServletRequest request) {
        return switch (key) {
            case ACCOUNT ->
                currentSubject().map(AuthRateLimitFilter::accountPayer).orElseGet(() -> "ip:" + clientIp(request));
            case ACCOUNT_OR_NETWORK ->
                currentSubject()
                        .map(AuthRateLimitFilter::accountPayer)
                        .orElseGet(() -> "ip:" + network(clientIp(request)));
            case ADDRESS -> "ip:" + clientIp(request);
            case NETWORK -> "ip:" + network(clientIp(request));
        };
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
