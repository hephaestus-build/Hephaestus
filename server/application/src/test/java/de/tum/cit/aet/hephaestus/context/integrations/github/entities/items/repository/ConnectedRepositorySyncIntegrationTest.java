package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.RecentWindow;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.SyncType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** What the database keeps of the sync of a connected repository. */
class ConnectedRepositorySyncIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    @Autowired
    private ConnectedRepositorySync sync;

    @Autowired
    private GitHubRepositories repositories;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private TransactionTemplate transactions;

    private long workspaceId;
    private long id;

    @BeforeEach
    void connectTheRepository() {
        var workspace = createWorkspace("synced", "synced", "synced", AccountType.ORG, persistUser("synced-owner"));
        connectActivitySource(workspace, ensureGitHubProvider());
        workspaceId = workspace.getId();
        long connectionId = connections
                .findActive(workspaceId, IntegrationKind.GITHUB)
                .orElseThrow()
                .getId();
        transactions.executeWithoutResult(
                status -> assertThat(repositories.add(workspaceId, connectionId, "course/repository", 7L))
                        .isPresent());
        id = repositories.find(workspaceId, connectionId, 7L).orElseThrow().id();
    }

    @Test
    void shouldKeepTheStateOfIssuesAndPullRequestsApart() {
        var issues = new RecentWindow("issue-page", NOW);
        var pullRequests = new RecentWindow("pull-request-page", NOW.plusSeconds(1));
        transactions.executeWithoutResult(status -> {
            sync.recordRead(id, SyncType.ISSUES, NOW.plusSeconds(2));
            sync.recordRead(id, SyncType.PULL_REQUESTS, NOW.plusSeconds(3));
            sync.recordRecentWindow(id, SyncCursorKind.ISSUE, issues);
            sync.recordRecentWindow(id, SyncCursorKind.PULL_REQUEST, pullRequests);
            sync.recordCursor(id, SyncCursorKind.ISSUE, "issue-cursor");
            sync.recordCursor(id, SyncCursorKind.PULL_REQUEST, "pull-request-cursor");
            sync.recordBackfill(id, SyncCursorKind.ISSUE, 10, 9, null);
            sync.recordBackfill(id, SyncCursorKind.PULL_REQUEST, 20, 19, null);
        });

        var stored = target();
        assertThat(stored.lastIssuesSyncedAt()).isEqualTo(NOW.plusSeconds(2));
        assertThat(stored.lastPullRequestsSyncedAt()).isEqualTo(NOW.plusSeconds(3));
        assertThat(stored.issueRecentWindow()).isEqualTo(issues);
        assertThat(stored.pullRequestRecentWindow()).isEqualTo(pullRequests);
        assertThat(stored.issueSyncCursor()).isEqualTo("issue-cursor");
        assertThat(stored.pullRequestSyncCursor()).isEqualTo("pull-request-cursor");
        assertThat(stored.issueBackfillHighWaterMark()).isEqualTo(10);
        assertThat(stored.issueBackfillCheckpoint()).isEqualTo(9);
        assertThat(stored.pullRequestBackfillHighWaterMark()).isEqualTo(20);
        assertThat(stored.pullRequestBackfillCheckpoint()).isEqualTo(19);
    }

    /** Without the count of the last restart, a repository whose work GitHub does not show would start again for ever. */
    @Test
    void shouldReadTheHistoryAgainOnlyOnceWhenNoMoreWorkWasStoredSince() {
        assertThat(restart(5, 3)).as("before the first read ended").isFalse();
        finishBackfill();
        assertThat(restart(5, 3)).isTrue();
        assertThat(target().pullRequestBackfillHighWaterMark()).isNull();

        finishBackfill();
        assertThat(restart(5, 3)).as("the restart brought nothing new").isFalse();
        assertThat(restart(6, 5)).as("all work of the last restart is stored").isTrue();
    }

    private void finishBackfill() {
        transactions.executeWithoutResult(status -> sync.recordBackfill(id, SyncCursorKind.PULL_REQUEST, 20, 0, NOW));
    }

    private boolean restart(int providerCount, long storedCount) {
        return Boolean.TRUE.equals(transactions.execute(
                status -> sync.restartBackfill(workspaceId, id, providerCount, storedCount, false)));
    }

    private SyncTarget target() {
        return sync.find(id).orElseThrow();
    }
}
