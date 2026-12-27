package de.tum.cit.aet.hephaestus.workspaces.spi;

import java.util.List;
import java.util.Map;

/** Mutations join the caller's workspace transaction and retain its workspace row lock. */
public interface WorkspaceCommands {
    void replaceReviewScope(long workspaceId, Map<Long, List<String>> targets);

    /**
     * Before one of two monitors of the same repository goes: the monitor that stays reviews what either one did. Does
     * nothing if the review scope does not name the monitor that goes.
     */
    void carryReviewScope(long workspaceId, long fromMonitorId, long toMonitorId);
}
