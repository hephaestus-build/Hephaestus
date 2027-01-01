package de.tum.cit.aet.hephaestus.accounts.clients.authorization;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpRequestGuard;
import de.tum.cit.aet.hephaestus.accounts.clients.spi.McpWorkspaceDirectory;
import de.tum.cit.aet.hephaestus.accounts.clients.spi.McpWriteAccess;
import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpCallGrant;
import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpClientGrant;
import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpClientGrantRepository;
import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.servlet.function.HandlerFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * Checks every request to a workspace MCP endpoint against its grant (ADR 0110 decision 10): the token's
 * audience is this endpoint, its session holds an active grant for this endpoint, and the grant's workspace
 * is the workspace that the slug names now. A slug that another workspace took over therefore never reaches it
 * with an old token. Each tool names the scope that its call needs, and the scope filter compares it.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
public class McpGrantGuard implements McpRequestGuard, McpWriteAccess {

    private static final String CHALLENGE =
            "de.tum.cit.aet.hephaestus.accounts.clients.authorization.McpGrantGuard.challenge";

    private final McpClientGrantRepository grants;
    private final McpWorkspaceDirectory workspaces;
    private final McpResources resources;
    private final McpChallenges challenges;

    McpGrantGuard(
            McpClientGrantRepository grants,
            McpWorkspaceDirectory workspaces,
            McpResources resources,
            MeterRegistry meterRegistry) {
        this.grants = grants;
        this.workspaces = workspaces;
        this.resources = resources;
        this.challenges = new McpChallenges(resources, meterRegistry);
    }

    @Override
    public ServerResponse filter(ServerRequest request, HandlerFunction<ServerResponse> next) throws Exception {
        String slug = request.pathVariable("workspaceSlug");
        var active = activeGrant(slug).orElse(null);
        if (active == null) return invalidToken(slug);
        request.attributes()
                .put(
                        McpCallGrant.ATTRIBUTE,
                        new McpCallGrant(
                                active.getWorkspaceId(),
                                active.getId(),
                                active.allowedScopes(),
                                active.getPasskeyVerifiedAt()));

        // The synchronous MCP transport turns tool refusals into JSON-RPC results. An OAuth challenge
        // belongs on the HTTP response and replaces that result before the transport writes its body.
        var result = next.handle(request);
        return request.attribute(CHALLENGE)
                .filter(ServerResponse.class::isInstance)
                .map(ServerResponse.class::cast)
                .orElse(result);
    }

    @Override
    public void requireCurrentAdmin(long workspaceId, String slug, long accountId) {
        var entry = McpCallGrant.current().orElseThrow(() -> new AccessDeniedException("No MCP grant"));
        var current = activeGrant(slug)
                .filter(grant -> entry.grantId().equals(grant.getId())
                        && entry.workspaceId() == workspaceId
                        && workspaceId == grant.getWorkspaceId()
                        && accountId == grant.getAccountId());
        // Only the output of a trial asks again, and reading it needs this scope.
        var refusal = challenge(slug, current, McpScope.PRACTICES_WRITE);
        if (refusal != null) {
            RequestContextHolder.currentRequestAttributes()
                    .setAttribute(CHALLENGE, refusal, RequestAttributes.SCOPE_REQUEST);
            throw new AccessDeniedException("MCP grant refused");
        }
        // Method security at entry saw the role in the request's workspace context. Read the membership again.
        if (!workspaces.hasAdminMembership(accountId, entry.workspaceId())) {
            throw new AccessDeniedException("Workspace admin membership required");
        }
    }

    private Optional<McpClientGrant> activeGrant(String slug) {
        String resource = resources.resourceFor(slug);
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || !(authentication.getPrincipal() instanceof Jwt jwt)
                || !List.of(resource).equals(jwt.getAudience())) {
            return Optional.empty();
        }
        return Optional.ofNullable(jwt.getClaimAsString("sid"))
                .flatMap(McpGrantGuard::uuid)
                .flatMap(grants::findActiveBySession)
                .filter(grant -> grant.getResource().equals(resource))
                .filter(grant -> workspaces
                        .findActiveBySlug(slug)
                        .map(workspace -> grant.getWorkspaceId().equals(workspace.id()))
                        .orElse(false));
    }

    private @Nullable ServerResponse challenge(String slug, Optional<McpClientGrant> grant, McpScope required) {
        if (grant.isEmpty()) return invalidToken(slug);
        return grant.get().allowedScopes().contains(required) ? null : insufficientScope(slug, required);
    }

    private ServerResponse invalidToken(String slug) {
        return refuse(slug, HttpStatus.UNAUTHORIZED, "invalid_token", null);
    }

    /** The answer to a tool call that needs a scope the grant lacks, so the client can ask for it (ADR 0110 decision 14). */
    @Override
    public ServerResponse insufficientScope(String slug, McpScope needed) {
        return refuse(slug, HttpStatus.FORBIDDEN, "insufficient_scope", needed.value());
    }

    private ServerResponse refuse(String slug, HttpStatus status, String error, @Nullable String scope) {
        challenges.count(error);
        return ServerResponse.status(status)
                .header(HttpHeaders.WWW_AUTHENTICATE, challenges.challenge(slug, error, scope))
                .build();
    }

    private static Optional<UUID> uuid(String value) {
        try {
            return Optional.of(UUID.fromString(value));
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }
}
