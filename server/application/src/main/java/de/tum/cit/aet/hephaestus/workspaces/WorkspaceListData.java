package de.tum.cit.aet.hephaestus.workspaces;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

public record WorkspaceListData(
        Long id,
        String workspaceSlug,
        String displayName,
        Workspace.WorkspaceStatus status,
        @Nullable Instant closingAt,
        @Nullable Instant eraseAfter,
        @Nullable Instant deletionRequestedAt,
        @Nullable String accountLogin,
        Instant createdAt,
        Boolean practicesEnabled,
        Boolean publicActivityEnabled) {

    /** A listed workspace with the account's role in it and, for an owner, one other owner. */
    public record Listed(
            Long workspaceId,
            Membership.WorkspaceRole role,
            @Nullable Long otherOwnerAccountId) {}
}
