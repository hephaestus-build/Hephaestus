package de.tum.cit.aet.hephaestus.accounts.clients.authorization;

import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpClientGrant;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventLogger;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Records who decided about which client, for which workspace, with which scopes, and whose grant it is. */
@Component
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class McpGrantAudit {

    private final AuthEventLogger authEvents;
    private final JsonMapper jsonMapper;

    McpGrantAudit(AuthEventLogger authEvents, JsonMapper jsonMapper) {
        this.authEvents = authEvents;
        this.jsonMapper = jsonMapper;
    }

    void record(AuthEvent.EventType type, McpClientGrant grant, Long actingAccountId) {
        record(type, grant, actingAccountId, null);
    }

    void record(AuthEvent.EventType type, McpClientGrant grant, Long actingAccountId, @Nullable String reason) {
        var details = jsonMapper
                .createObjectNode()
                .put("grantId", grant.getId().toString())
                .put("clientId", grant.getClientId())
                .put("scopes", grant.getScopes())
                .put("grantAccountId", grant.getAccountId())
                // The grant row holds the time and the credential; the event says that the approval rested on them.
                .put("passkey", grant.getPasskeyVerifiedAt() != null);
        if (reason != null) {
            details.put("reason", reason);
        }
        authEvents
                .event(type, AuthEvent.Result.SUCCESS)
                .account(actingAccountId)
                .workspace(grant.getWorkspaceId())
                .details(details.toString())
                .record();
    }
}
