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
        String accountLogin,
        Instant createdAt,
        Boolean practicesEnabled,
        Boolean publicActivityEnabled) {}
