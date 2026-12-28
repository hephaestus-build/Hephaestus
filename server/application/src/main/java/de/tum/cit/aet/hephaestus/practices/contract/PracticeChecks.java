package de.tum.cit.aet.hephaestus.practices.contract;

import org.jspecify.annotations.Nullable;

public interface PracticeChecks {
    boolean hasPractices(long workspaceId);

    SendingModes sendingModes(long workspaceId);

    OverviewPracticeUpdates practiceUpdates(long workspaceId);

    record SendingModes(boolean automatic, boolean onRequest, boolean workCopyEnabled) {}

    record OverviewPracticeUpdates(int total, @Nullable String name) {}
}
