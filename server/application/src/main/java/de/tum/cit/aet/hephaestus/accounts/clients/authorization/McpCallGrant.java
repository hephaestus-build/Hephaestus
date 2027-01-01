package de.tum.cit.aet.hephaestus.accounts.clients.authorization;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpScope;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * The grant that the guard checked for a workspace MCP request. The guard leaves it on the request, so
 * the scope check and the config audit trail read the grant that was checked, not one they look up again.
 *
 * @param workspaceId the workspace whose endpoint the request reached, which the grant belongs to
 * @param grantId the grant's id, which the config audit trail records as the client that made a change
 * @param scopes the scopes whose tools the client may call, with those that a granted scope includes
 * @param passkeyVerifiedAt when the approving account confirmed with a passkey at consent, or null when the grant holds
 *     no passkey proof
 */
@NamedInterface("mcp-call-grant")
public record McpCallGrant(
        long workspaceId,
        UUID grantId,
        Set<McpScope> scopes,
        @Nullable Instant passkeyVerifiedAt) {
    public McpCallGrant {
        scopes = Set.copyOf(scopes);
    }

    /** The request attribute that holds the checked grant. */
    public static final String ATTRIBUTE = "de.tum.cit.aet.hephaestus.accounts.clients.authorization.McpCallGrant";

    /** The grant of the current request, if it is a workspace MCP request that passed the guard. */
    public static Optional<McpCallGrant> current() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes == null) {
            return Optional.empty();
        }
        return attributes.getAttribute(ATTRIBUTE, RequestAttributes.SCOPE_REQUEST) instanceof McpCallGrant grant
                ? Optional.of(grant)
                : Optional.empty();
    }
}
