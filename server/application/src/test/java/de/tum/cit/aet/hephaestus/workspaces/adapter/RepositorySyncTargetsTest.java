package de.tum.cit.aet.hephaestus.workspaces.adapter;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SyncTargetProvider.RecentWindow;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SyncTargetProvider.SyncPass;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SyncTargetProvider.SyncType;
import de.tum.cit.aet.hephaestus.work.workspace.adapter.RepositorySyncTargets;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositorySyncScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositorySyncScope.ErrorPass;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositorySyncScope.MonitoredWork;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositorySyncScope.SyncedPart;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Each sync vocabulary value reaches the Workspaces sync scope as the part of the same name. */
class RepositorySyncTargetsTest extends BaseUnitTest {
    private static final Instant AT = Instant.parse("2026-12-18T10:00:00Z");

    private final RepositorySyncScope scope = mock(RepositorySyncScope.class);
    private final RepositorySyncTargets targets = new RepositorySyncTargets(scope, mock(ConnectionService.class));

    @ParameterizedTest
    @EnumSource(SyncType.class)
    void shouldStoreEachSyncTypeAsThePartOfTheSameName(SyncType type) {
        targets.updateSyncTimestamp(7L, type, AT);
        targets.updateScopeSyncTimestamp(2L, type, AT);

        verify(scope).recordSynced(7L, SyncedPart.valueOf(type.name()), AT);
        verify(scope).recordScopeSynced(2L, SyncedPart.valueOf(type.name()), AT);
    }

    @ParameterizedTest
    @EnumSource(SyncPass.class)
    void shouldStoreEachPassErrorOnThePassOfTheSameName(SyncPass pass) {
        targets.updateSyncError(7L, pass, "rate limited");

        verify(scope).recordSyncError(7L, ErrorPass.valueOf(pass.name()), "rate limited");
    }

    @ParameterizedTest
    @EnumSource(SyncCursorKind.class)
    void shouldStoreEachCursorOnTheWorkOfTheSameName(SyncCursorKind kind) {
        targets.updateSyncCursor(7L, kind, "cursor");
        targets.updateRecentWindow(7L, kind, new RecentWindow("resume", AT));
        targets.updateRecentWindow(7L, kind, null);

        var work = MonitoredWork.valueOf(kind.name());
        verify(scope).recordSyncCursor(7L, work, "cursor");
        verify(scope).recordRecentWindow(7L, work, "resume", AT);
        verify(scope).recordRecentWindow(7L, work, null, null);
    }

    @Test
    void shouldStoreIssueAndPullRequestBackfillStateApart() {
        targets.updateIssueBackfillState(7L, 100, 40, AT);
        targets.updatePullRequestBackfillState(7L, 50, null, null);

        verify(scope).recordBackfillState(7L, MonitoredWork.ISSUE, 100, 40, AT);
        verify(scope).recordBackfillState(7L, MonitoredWork.PULL_REQUEST, 50, null, null);
    }
}
