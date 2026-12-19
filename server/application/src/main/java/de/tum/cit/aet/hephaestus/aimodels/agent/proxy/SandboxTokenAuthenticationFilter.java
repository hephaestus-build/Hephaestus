package de.tum.cit.aet.hephaestus.aimodels.agent.proxy;

import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenInvalidException;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenVerifier;
import de.tum.cit.aet.hephaestus.agentruns.gateway.AgentNextController;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxGatewayConnector;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.observability.StructuredLogKeys;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.InetAddress;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates a sandbox on the agent routes: a sandbox token whose signature holds, and whose sandbox is live
 * before its shutdown, from the same address as its first call ({@link AgentSandboxes#authenticate}). The principal is
 * the {@link AgentSandboxes.LiveSandbox}. Every refused token gets the same {@code 401}.
 */
final class SandboxTokenAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER = "Bearer ";
    static final List<String> LOG_CONTEXT_KEYS = List.of(
            StructuredLogKeys.SANDBOX_NAME,
            StructuredLogKeys.SUBJECT_KEY,
            StructuredLogKeys.WORKSPACE_ID,
            StructuredLogKeys.RUN_ID,
            StructuredLogKeys.RUN_EPOCH,
            StructuredLogKeys.REVIEW_ID,
            StructuredLogKeys.JOB_ID,
            StructuredLogKeys.JOB_ATTEMPT);

    private final AttemptTokenVerifier verifier;
    private final @Nullable AgentSandboxes sandboxes;
    private final ProxyAccounting accounting;
    private final SecurityContextHolderStrategy contexts = SecurityContextHolder.getContextHolderStrategy();

    /** @param sandboxes null where this process owns no sandboxes, which refuses every token */
    SandboxTokenAuthenticationFilter(
            AttemptTokenVerifier verifier, @Nullable AgentSandboxes sandboxes, ProxyAccounting accounting) {
        this.verifier = verifier;
        this.sandboxes = sandboxes;
        this.accounting = accounting;
    }

    /** Async response completion crosses the same authenticated gateway boundary as its initial dispatch. */
    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        request.setAttribute(AgentNextController.REQUEST_STARTED_AT, System.nanoTime());
        var authentication = authenticate(request);
        if (authentication == null || authentication.sandbox().isEmpty()) {
            accounting.gatewayRefused(
                    authentication != null && authentication.foreignAddress()
                            ? SandboxGatewayRefusal.FOREIGN_ADDRESS
                            : SandboxGatewayRefusal.UNAUTHENTICATED);
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }
        var live = authentication.sandbox().orElseThrow();
        var previous = MDC.getCopyOfContextMap();
        var context = contexts.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(live, null, List.of()));
        contexts.setContext(context);
        // The resolver adds the checked run and epoch. No enclosing run belongs to this request; all of its
        // correlation is restored when the request ends, including when a handler fails.
        for (String key : LOG_CONTEXT_KEYS) MDC.remove(key);
        MDC.put(StructuredLogKeys.SANDBOX_NAME, live.claimName());
        MDC.put(StructuredLogKeys.SUBJECT_KEY, live.subjectKey());
        MDC.put(StructuredLogKeys.WORKSPACE_ID, Long.toString(live.workspaceId()));
        String reviewId = live.reviewId();
        if (reviewId != null) MDC.put(StructuredLogKeys.REVIEW_ID, reviewId);
        try {
            chain.doFilter(request, response);
        } finally {
            contexts.clearContext();
            if (previous == null) MDC.clear();
            else MDC.setContextMap(previous);
        }
    }

    private AgentSandboxes.@Nullable Authentication authenticate(HttpServletRequest request) {
        String authorization = request.getHeader("Authorization");
        AgentSandboxes owner = sandboxes;
        if (owner == null || authorization == null || !authorization.regionMatches(true, 0, BEARER, 0, BEARER.length()))
            return null;
        String address = privatePeerAddress(request);
        if (address == null) return null;
        try {
            return owner.authenticate(
                    verifier.verifySandbox(
                            authorization.substring(BEARER.length()).trim()),
                    address);
        } catch (AttemptTokenInvalidException invalid) {
            return null;
        }
    }

    static @Nullable String privatePeerAddress(HttpServletRequest request) {
        if (!(request.getAttribute(SandboxGatewayConnector.PEER_ATTRIBUTE) instanceof String peer)) return null;
        String address;
        try {
            address = InetAddress.ofLiteral(peer).getHostAddress();
        } catch (IllegalArgumentException invalid) {
            return null;
        }
        // An IPv6 zone identifies a local interface, which can differ between gateway replicas.
        int scope = address.indexOf('%');
        if (scope >= 0) address = address.substring(0, scope);
        return JobTokenAuthenticationFilter.isPrivateIp(address) ? address : null;
    }
}
