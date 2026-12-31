package de.tum.cit.aet.hephaestus.work.registry;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** The kinds of SCM work, once an erasure took the author off the stored row and no identity names the person. */
class SourceSuppressionsIntegrationTest extends BaseIntegrationTest {
    /** Fresh for each test, far above every sequence. */
    private final long base = ThreadLocalRandom.current().nextLong(1L << 40, 1L << 50);

    private final long repository = base + 0;
    private final long erasedIssue = base + 1;
    private final long otherIssue = base + 2;
    private final long erasedPull = base + 3;
    private final long otherPull = base + 4;
    private final long reviewOfErasedPull = base + 5;
    private final long erasedReview = base + 6;
    private final long otherReview = base + 7;

    @Autowired
    private SourceSuppressions sources;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private UserRepository users;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private JdbcTemplate jdbc;

    private SchemaRowSeeder seed;
    private long provider;
    private long workspace;
    private long otherWorkspace;

    @BeforeEach
    void storeWorkOfAnErasedPersonAndOfAnother() {
        seed = new SchemaRowSeeder(jdbc);
        var github = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITHUB, "https://" + UUID.randomUUID() + ".example.test"));
        provider = Objects.requireNonNull(github.getId());
        long erased = Objects.requireNonNull(users.saveAndFlush(TestUserFactory.createUser(42L, "erased", github))
                .getId());
        long other = Objects.requireNonNull(users.saveAndFlush(TestUserFactory.createUser(84L, "other", github))
                .getId());
        workspace = workspace();
        otherWorkspace = workspace();
        databaseTestUtils.erase(provider, "42", "");
        seed.insert(
                "github.repository",
                Map.of("id", repository, "provider_id", provider, "native_id", repository, "name", "source"));
        work(erasedIssue, false, erased);
        work(otherIssue, false, other);
        work(erasedPull, true, erased);
        work(otherPull, true, other);
        review(reviewOfErasedPull, erasedPull, other);
        review(erasedReview, otherPull, erased);
        review(otherReview, otherPull, other);
    }

    @Test
    void shouldWithholdEachKindOfWorkWhoseAuthorAnErasureTookOff() {
        assertThat(jdbc.queryForObject(
                        "SELECT (SELECT count(*) FROM github.issue WHERE author_id IS NULL AND id = ?)"
                                + " + (SELECT count(*) FROM github.pull_request WHERE author_id IS NULL AND id = ?)",
                        Integer.class,
                        erasedIssue,
                        erasedPull))
                .as("the stored work names the erased person no more")
                .isEqualTo(2);

        assertThat(sources.suppressed(workspace, "scm.issue", List.of(erasedIssue, otherIssue)))
                .containsExactly(erasedIssue);
        assertThat(sources.suppressed(workspace, "scm.pull_request", List.of(erasedPull, otherPull)))
                .containsExactly(erasedPull);
        assertThat(sources.suppressed(
                        workspace, "scm.pull_request_review", List.of(reviewOfErasedPull, erasedReview, otherReview)))
                .as("a review is withheld for its own author and for the author of its pull request")
                .containsExactlyInAnyOrder(reviewOfErasedPull, erasedReview);
    }

    @Test
    void shouldAnswerForNoWorkThatTheWorkspaceDoesNotHold() {
        assertThat(sources.suppressed(otherWorkspace, "scm.issue", List.of(erasedIssue)))
                .isEmpty();
        assertThat(sources.suppressed(otherWorkspace, "scm.pull_request", List.of(erasedPull)))
                .isEmpty();
        assertThat(sources.suppressed(otherWorkspace, "scm.pull_request_review", List.of(erasedReview)))
                .isEmpty();
    }

    @Test
    void shouldWithholdWorkWithoutAnItemOnlyWhereTheWorkspaceIsConnectedToItsServer() {
        monitorRepositoryAt(
                otherWorkspace, providers.findById(provider).orElseThrow().getServerUrl());
        long elsewhere = workspace();
        monitorRepositoryAt(elsewhere, "https://" + UUID.randomUUID() + ".example.test");

        assertThat(sources.suppressed(otherWorkspace, "scm.issue", List.of(erasedIssue, otherIssue)))
                .containsExactly(erasedIssue);
        assertThat(sources.suppressed(otherWorkspace, "scm.pull_request", List.of(erasedPull, otherPull)))
                .containsExactly(erasedPull);
        assertThat(sources.suppressed(elsewhere, "scm.issue", List.of(erasedIssue)))
                .as("a repository with the same number at another server is another repository")
                .isEmpty();
    }

    private void monitorRepositoryAt(long workspaceId, String serverUrl) {
        seed.insert(
                "connection",
                Map.of(
                        "id",
                        base + workspaceId,
                        "workspace_id",
                        workspaceId,
                        "kind",
                        "GITHUB",
                        "state",
                        "ACTIVE",
                        "github_installation_id",
                        base + workspaceId,
                        "server_url",
                        serverUrl,
                        "origin",
                        ScmOrigin.of(serverUrl).orElseThrow(),
                        "config",
                        "{\"mode\":\"GITHUB_APP\",\"enabledStreams\":[]}"));
        var namespace = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, serverUrl)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITHUB, serverUrl)));
        seed.insert(
                "github.connected_repository",
                Map.of(
                        "id",
                        base + workspaceId,
                        "native_id",
                        repository,
                        "workspace_id",
                        workspaceId,
                        "provider_id",
                        Objects.requireNonNull(namespace.getId()),
                        "connection_id",
                        base + workspaceId,
                        "name_with_owner",
                        "source/" + workspaceId,
                        "generated_paths",
                        "[]"));
    }

    private long workspace() {
        return Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("erased-author-" + UUID.randomUUID()))
                .getId());
    }

    private void work(long id, boolean pullRequest, long author) {
        seed.insert(
                pullRequest ? "github.pull_request" : "github.issue",
                Map.of(
                        "id",
                        id,
                        "provider_id",
                        provider,
                        "native_id",
                        id,
                        "repository_id",
                        repository,
                        "author_id",
                        author,
                        "number",
                        id - base,
                        "state",
                        "OPEN"));
        hold(pullRequest ? "scm.pull_request" : "scm.issue", id);
    }

    private void review(long id, long pull, long author) {
        seed.insert(
                "github.review",
                Map.of(
                        "id",
                        id,
                        "provider_id",
                        provider,
                        "native_id",
                        id,
                        "pull_request_id",
                        pull,
                        "author_id",
                        author,
                        "state",
                        "APPROVED"));
        hold("scm.pull_request_review", id);
    }

    private void hold(String kind, long source) {
        jdbc.update(
                "INSERT INTO item(workspace_id,kind,source_tool,source_id) VALUES (?,?,?,?)",
                workspace,
                kind,
                WorkspaceTestFixtures.toolOf(kind),
                source);
    }
}
