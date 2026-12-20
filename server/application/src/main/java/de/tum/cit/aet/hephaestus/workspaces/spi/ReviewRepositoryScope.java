package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewRepositoryTarget;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeMode;
import java.util.List;
import java.util.function.IntSupplier;

/**
 * The repositories that a workspace's review scope covers. The module that indexes the monitored repositories answers,
 * so workspace setup and reviews do not depend on that module.
 */
public interface ReviewRepositoryScope {
    /** Selected repositories that have an indexed item, in item ID order. */
    List<ReviewRepositoryTarget> selected(long workspaceId);

    /** True when the review scope covers at least one monitored repository of the workspace. */
    boolean hasInScope(long workspaceId);

    /** Read only the count that the scope requires. */
    static int countInScope(ReviewScopeMode mode, IntSupplier monitoredCount, IntSupplier selectedCount) {
        return switch (mode) {
            case ALL -> monitoredCount.getAsInt();
            case SELECTED -> selectedCount.getAsInt();
        };
    }
}
