package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService.TransitionRequest;
import de.tum.cit.aet.hephaestus.connections.oauth.OAuthStateNonceStore;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The end of a connection erases the workspace's source-control data only if that connection was active. The two cases
 * share their rows, so the disconnect of the active connection proves that an erasure reaches each of them.
 */
class ConnectionEndErasureIntegrationTest extends BaseIntegrationTest {
    private static final String GITLAB = "https://gitlab.example.com";

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionService service;

    @Autowired
    private OAuthStateNonceStore connectAttempts;

    @Autowired
    private List<ConnectionStrategy> strategies;

    @Autowired
    private IdentityProviderRepository identityProviders;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private JdbcTemplate jdbc;

    private Workspace workspace;
    private long repository;
    private UUID result;
    private UUID feedback;

    @BeforeEach
    void connectGitLabWithReviewedWork() {
        databaseTestUtils.cleanDatabase();
        var scenario = data.scenario();
        workspace = scenario.workspace();
        WorkspaceTestFixtures.connectGitLab(connections, workspace, GITLAB);
        repository = monitoredRepository();
        result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now().minus(Duration.ofHours(1)))
                .getId();
        feedback = feedbackOn(result);
    }

    @Test
    void shouldKeepTheDataOfTheActiveConnectionWhenAConnectionThatWasNeverActiveEnds() {
        String nonce = UUID.randomUUID().toString().replace("-", "");
        connectAttempts.issue(nonce, workspace.getId(), IntegrationKind.GITHUB, Instant.now());
        var attempt = connection(IntegrationKind.GITHUB);
        assertThat(attempt.getState()).isEqualTo(IntegrationState.PENDING);

        disconnect(attempt);

        assertThat(connection(IntegrationKind.GITHUB).getState()).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(connection(IntegrationKind.GITLAB).getState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(monitors.findByWorkspaceId(workspace.getId())).hasSize(1);
        assertThat(repositories.findById(repository)).isPresent();
        assertThat(count("SELECT count(*) FROM result WHERE id = ?", result)).isOne();
        assertThat(count("SELECT count(*) FROM feedback WHERE id = ?", feedback))
                .isOne();
        assertThat(erasuresOf(attempt))
                .as("a recovery must not repeat an erasure that did not happen")
                .isZero();
    }

    @Test
    void shouldEraseTheDataWhenTheActiveConnectionEnds() {
        var active = connection(IntegrationKind.GITLAB);

        disconnect(active);

        assertThat(connection(IntegrationKind.GITLAB).getState()).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(monitors.findByWorkspaceId(workspace.getId())).isEmpty();
        assertThat(repositories.findById(repository)).isEmpty();
        assertThat(count("SELECT count(*) FROM result WHERE id = ?", result)).isZero();
        assertThat(count("SELECT count(*) FROM feedback WHERE id = ?", feedback))
                .isZero();
        assertThat(erasuresOf(active)).isOne();
    }

    private void disconnect(Connection connection) {
        service.disconnect(
                connection,
                new TransitionRequest(
                        IntegrationState.UNINSTALLED,
                        "DISCONNECT",
                        "SYSTEM",
                        "test",
                        UUID.randomUUID().toString(),
                        null),
                strategies.stream()
                        .filter(strategy -> strategy.kind() == connection.getKind())
                        .findFirst()
                        .orElseThrow());
    }

    private Connection connection(IntegrationKind kind) {
        return connections.findByWorkspaceId(workspace.getId()).stream()
                .filter(candidate -> candidate.getKind() == kind)
                .findFirst()
                .orElseThrow();
    }

    private long monitoredRepository() {
        var provider = identityProviders
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, GITLAB)
                .orElseGet(() -> identityProviders.save(new IdentityProvider(IdentityProviderType.GITLAB, GITLAB)));
        var project = new Repository();
        project.setNativeId(9001L);
        project.setName("project");
        project.setNameWithOwner("group/project");
        project.setHtmlUrl(GITLAB + "/group/project");
        project.setVisibility(Repository.Visibility.PRIVATE);
        project.setDefaultBranch("main");
        project.setPushedAt(Instant.now());
        project.setCreatedAt(Instant.now());
        project.setUpdatedAt(Instant.now());
        project.setProviderId(Objects.requireNonNull(provider.getId()));
        var saved = repositories.save(project);
        monitors.save(WorkspaceTestFixtures.repositoryMonitor(workspace, "group/project", 9001L));
        return Objects.requireNonNull(saved.getId());
    }

    private UUID feedbackOn(UUID basis) {
        var id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO feedback (id, workspace_id, review_id, item_id, person_account_id, destination, state, body,
                    created_at)
                SELECT ?, workspace_id, review_id, item_id, person_account_id, 'PRACTICE_PAGE', 'READY',
                    'Name the failing case in the test.', now()
                FROM result WHERE id = ?
                """, id, basis);
        jdbc.update("""
                INSERT INTO feedback_basis (id, workspace_id, feedback_id, result_id, person_account_id, ordinal)
                SELECT ?, workspace_id, ?, id, person_account_id, 0 FROM result WHERE id = ?
                """, UUID.randomUUID(), id, basis);
        return id;
    }

    private long erasuresOf(Connection connection) {
        return count(
                "SELECT count(*) FROM privacy_journal WHERE kind = 'CONNECTION_ERASED' AND refs->>'connectionId' = ?",
                Long.toString(Objects.requireNonNull(connection.getId())));
    }

    private long count(String sql, Object... arguments) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, arguments));
    }
}
