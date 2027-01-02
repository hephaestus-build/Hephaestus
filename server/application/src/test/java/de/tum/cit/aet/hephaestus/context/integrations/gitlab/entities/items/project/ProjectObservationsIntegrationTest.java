package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.ReadersRead;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql.GitLabProjectResponse;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.MemberOrigin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
    private ProjectReaders readers;

    @Autowired
    private ProjectMemberRepository members;

    @Autowired
    private TransactionTemplate transactions;

    private long workspaceId;
    private long connectionId;
    private long serverId;
    private long connectedId;

    @BeforeEach
    void connectTheProject() {
        var provider = ensureGitLabProvider();
        serverId = Objects.requireNonNull(provider.getId());
        var workspace =
                createWorkspace("observed", "observed", "observed", AccountType.ORG, persistUser("observed-owner"));
        connectActivitySource(workspace, provider);
        workspaceId = workspace.getId();
        connectionId = connections
                .findActive(workspaceId, IntegrationKind.GITLAB)
                .orElseThrow()
                .getId();
        transactions.executeWithoutResult(
                status -> assertThat(connectedProjects.add(workspaceId, connectionId, PATH, NATIVE_ID))
                        .isPresent());
        connectedId = connected
                .findByWorkspaceIdAndConnectionIdAndNativeId(workspaceId, connectionId, NATIVE_ID)
                .orElseThrow()
                .getId();
    }

    @Test
    void shouldKeepTheNewestFeatureAccessAndForgetALevelThatIsNoLongerKnown() {
        long project = Objects.requireNonNull(Objects.requireNonNull(projects.store(answer(), serverId, read()))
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

        assertThat(projects.store(answer(), serverId, stale)).isNotNull();
        var afterStale = connected.findById(connectedId).orElseThrow();
        assertThat(afterStale.getUnavailableSince()).isEqualTo(lost.getUnavailableSince());
        assertThat(afterStale.getUnavailableRetryAt()).isEqualTo(lost.getUnavailableRetryAt());
        assertThat(afterStale.getRepositoryVisibilityConfirmedAt()).isNull();

        assertThat(projects.store(answer(), serverId, read())).isNotNull();
        var recovered = connected.findById(connectedId).orElseThrow();
        assertThat(recovered.getUnavailableSince()).isNull();
        assertThat(recovered.getUnavailableRetryAt()).isNull();
        assertThat(recovered.getRepositoryVisibilityConfirmedAt()).isNull();
    }

    /** GitLab's list has not said yet what gave a row of unknown origin, so it can stand for a group the person left. */
    @ParameterizedTest
    @CsvSource({
        "DIRECT,REPORTER,true",
        "INHERITED,OWNER,true",
        "DIRECT,GUEST,false",
        "DIRECT,PLANNER,false",
        "UNKNOWN,OWNER,false"
    })
    void shouldProveThatAMemberReadsCodeOnlyWithAKnownOriginAndARoleThatReadsCode(
            MemberOrigin origin, String accessLevel, boolean reads) {
        long project = Objects.requireNonNull(Objects.requireNonNull(projects.store(answer(), serverId, read()))
                        .project())
                .getId();
        var person =
                TestUserFactory.ensureUser(fixtureSql, userRepository, "observed-member", 501L, ensureGitLabProvider());
        transactions.executeWithoutResult(
                status -> members.store(project, person.getId(), origin.name(), accessLevel, null, null));

        assertThat(readers.readByEveryCollaborator(
                        List.of(project), serverId, IdentityProviderType.GITLAB, Set.of(501L)))
                .isEqualTo(reads ? Set.of(project) : Set.of());
    }

    private void featureAccess(long project, @Nullable ProjectFeatureAccess issues, Instant readAt) {
        transactions.executeWithoutResult(status -> observations.featureAccess(
                project, issues, ProjectFeatureAccess.ENABLED, ProjectFeatureAccess.PRIVATE, readAt));
    }

    private ReadersRead read() {
        return observations
                .capture(workspaceId, serverId, connectionId, connectedId)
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
