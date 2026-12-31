package de.tum.cit.aet.hephaestus.work.integrations.gitlab.project;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabProjectResponse;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReaders.ReadersRead;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** What the database keeps of GitLab's answers about a connected project when they arrive late or change. */
class ProjectObservationsIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final long NATIVE_ID = 123L;
    private static final String PATH = "course/project";

    @Autowired
    private ProjectObservationStore observations;

    @Autowired
    private Projects projects;

    @Autowired
    private ProjectRepository stored;

    @Autowired
    private ConnectedProjects connectedProjects;

    @Autowired
    private ConnectedProjectRepository connected;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private TransactionTemplate transactions;

    private long workspaceId;
    private long connectionId;
    private long providerId;
    private long connectedId;

    @BeforeEach
    void connectTheProject() {
        var provider = ensureGitLabProvider();
        providerId = Objects.requireNonNull(provider.getId());
        var workspace =
                createWorkspace("observed", "observed", "observed", AccountType.ORG, persistUser("observed-owner"));
        connectActivitySource(workspace, provider);
        workspaceId = workspace.getId();
        connectionId = connections
                .findActive(workspaceId, IntegrationKind.GITLAB)
                .orElseThrow()
                .getId();
        transactions.executeWithoutResult(status -> connectedProjects
                .add(workspaceId, connectionId, PATH, NATIVE_ID)
                .orElseThrow());
        connectedId = connected
                .findByWorkspaceIdAndConnectionIdAndNativeId(workspaceId, connectionId, NATIVE_ID)
                .orElseThrow()
                .getId();
    }

    @Test
    void shouldKeepTheNewestFeatureAccessAndForgetALevelThatIsNoLongerKnown() {
        long project = Objects.requireNonNull(Objects.requireNonNull(projects.store(answer(), providerId, read()))
                        .project())
                .getId();
        var first = Instant.parse("2026-12-01T10:00:00Z");

        featureAccess(project, ProjectFeatureAccess.ENABLED, first);
        featureAccess(project, ProjectFeatureAccess.PRIVATE, first.minusSeconds(60));
        assertThat(stored.findById(project).orElseThrow().getIssuesAccess())
                .as("an answer that was asked for earlier")
                .isEqualTo(ProjectFeatureAccess.ENABLED);

        featureAccess(project, null, first.plusSeconds(60));
        var newest = stored.findById(project).orElseThrow();
        assertThat(newest.getIssuesAccess()).isNull();
        assertThat(newest.getRepositoryAccess()).isEqualTo(ProjectFeatureAccess.PRIVATE);
    }

    @Test
    void shouldRecoverWithAFreshAnswerAfterRejectingAnOverlappingOne() {
        var stale = read();
        observations.recordLoss(stale);
        var lost = connected.findById(connectedId).orElseThrow();
        assertThat(lost.getUnavailableSince()).isNotNull();

        assertThat(projects.store(answer(), providerId, stale)).isNotNull();
        var afterStale = connected.findById(connectedId).orElseThrow();
        assertThat(afterStale.getUnavailableSince()).isEqualTo(lost.getUnavailableSince());
        assertThat(afterStale.getUnavailableRetryAt()).isEqualTo(lost.getUnavailableRetryAt());
        assertThat(afterStale.getRepositoryVisibilityConfirmedAt()).isNull();

        assertThat(projects.store(answer(), providerId, read())).isNotNull();
        var recovered = connected.findById(connectedId).orElseThrow();
        assertThat(recovered.getUnavailableSince()).isNull();
        assertThat(recovered.getUnavailableRetryAt()).isNull();
        assertThat(recovered.getRepositoryVisibilityConfirmedAt()).isNull();
    }

    private void featureAccess(long project, @Nullable ProjectFeatureAccess issues, Instant readAt) {
        transactions.executeWithoutResult(status -> observations.featureAccess(
                project, issues, ProjectFeatureAccess.ENABLED, ProjectFeatureAccess.PRIVATE, readAt));
    }

    private ReadersRead read() {
        return observations
                .capture(workspaceId, providerId, connectionId, connectedId)
                .forRepository(NATIVE_ID);
    }

    private static GitLabProjectResponse answer() {
        return new GitLabProjectResponse(
                "gid://gitlab/Project/" + NATIVE_ID,
                PATH,
                "project",
                "https://gitlab.com/" + PATH,
                null,
                "private",
                false,
                null,
                null,
                null,
                null);
    }
}
