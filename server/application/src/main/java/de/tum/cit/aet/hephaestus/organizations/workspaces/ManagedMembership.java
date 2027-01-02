package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.RoleSource;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * What a workspace stores about a person, for its admins.
 *
 * @param joinedAt null if the row only keeps that an admin hid somebody who never was a member
 */
public record ManagedMembership(
        long accountId,
        WorkspaceRole role,
        RoleSource roleSource,
        @Nullable Instant joinedAt,
        @Nullable Instant leftAt,
        boolean hidden) {}
