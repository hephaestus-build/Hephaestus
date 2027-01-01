package de.tum.cit.aet.hephaestus.accounts.auditlog.internal;

import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.clients.authorization.McpCallGrant;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditActorKind;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Who caused a configuration change, resolved from the security context rather than passed in by the
 * producer — so a producer can neither forget it nor spoof it.
 *
 * @param emergencyAccessId the grant used to reach this workspace on
 *     instance-admin authority instead of membership. Same source of truth as the {@code auth_event}
 *     trail, so the two viewers cannot disagree about one action.
 * @param mcpClientGrantId the MCP client grant that the request's grant guard checked, when an MCP client made
 *     the change for the account
 */
record ConfigAuditActor(
        ConfigAuditActorKind kind,
        @Nullable Long accountId,
        @Nullable Long actingAccountId,
        @Nullable Long emergencyAccessId,
        @Nullable UUID mcpClientGrantId) {
    /**
     * The kind is decided by whether anyone is <em>authenticated</em>, not by whether their id parses.
     * Those are different questions, and conflating them is how an audit trail starts lying: derive the
     * kind from the id and a signed-in human whose token subject is unreadable gets filed as
     * {@link ConfigAuditActorKind#SYSTEM} — "a background job did this" — which is exactly the
     * confusion {@code actor_kind} exists to prevent.
     *
     * <p>So: no authentication at all means SYSTEM (a seeder, scheduler, or platform-event handler).
     * An authenticated principal is a USER even if the subject cannot be resolved to
     * an account id, in which case the id is left null — honest about who acted and honest about what
     * we failed to resolve. Production subjects are always numeric ({@code HephaestusJwtIssuer} writes
     * {@code String.valueOf(accountId)}), so the unresolved case is not reachable there.
     *
     * <p>Unauthenticated work is SYSTEM and never elevated. Elevation describes an account reaching a workspace.
     */
    static ConfigAuditActor fromSecurityContext(@Nullable Long emergencyAccessId) {
        if (!CurrentAccount.isAuthenticated()) {
            return new ConfigAuditActor(ConfigAuditActorKind.SYSTEM, null, null, null, null);
        }
        Long accountId = CurrentAccount.idOrNull();
        UUID grantId = McpCallGrant.current().map(McpCallGrant::grantId).orElse(null);
        return new ConfigAuditActor(ConfigAuditActorKind.USER, accountId, null, emergencyAccessId, grantId);
    }
}
