package de.tum.cit.aet.hephaestus.platform.audit.spi;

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
public record ConfigAuditActor(
        ConfigAuditActorKind kind,
        @Nullable Long accountId,
        @Nullable Long actingAccountId,
        @Nullable Long emergencyAccessId,
        @Nullable UUID mcpClientGrantId) {}
