package de.tum.cit.aet.hephaestus.practices.contract;

import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import org.jspecify.annotations.Nullable;

public interface PracticeChecks {
    boolean hasPractices(long workspaceId);

    SendingModes sendingModes(long workspaceId);

    OverviewPracticeUpdates practiceUpdates(WorkspaceContext workspace);

    record SendingModes(boolean automatic, boolean onRequest, boolean workCopyEnabled) {}

    record OverviewPracticeUpdates(int total, @Nullable String name) {}
}
