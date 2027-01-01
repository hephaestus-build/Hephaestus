package de.tum.cit.aet.hephaestus.context.entities.items.registry;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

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
    private TransactionTemplate transactions;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ProviderUserRepository users;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    private SchemaRowSeeder seed;
    private long provider;
    private long workspace;
    private long otherWorkspace;
    private long root;
    private final Map<Long, ItemRef> selections = new HashMap<>();

    @BeforeEach
    void storeWorkOfAnErasedPersonAndOfAnother() {
        seed = new SchemaRowSeeder(fixtureRows);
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
                Map.of("id", repository, "server_id", provider, "native_id", repository, "name", "source"));
        monitorRepositoryAt(workspace, github.getServerUrl());
        root = StoredWorkFixtures.selectPlace(workspace, base + workspace, repository)
                .itemId();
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
        assertThat(fixtureRows.queryForObject(
                        "SELECT (SELECT count(*) FROM github.issue WHERE author_id IS NULL AND id = ?)"
                                + " + (SELECT count(*) FROM github.pull_request WHERE author_id IS NULL AND id = ?)",
                        Integer.class,
                        erasedIssue,
                        erasedPull))
                .as("the stored work names the erased person no more")
                .isEqualTo(2);

        inWorkspace(workspace, () -> {
            assertThat(sources.suppressed(workspace, ItemKind.GITHUB_ISSUE, List.of(erasedIssue, otherIssue)))
                    .containsExactly(erasedIssue);
            assertThat(sources.suppressed(workspace, ItemKind.GITHUB_PULL_REQUEST, List.of(erasedPull, otherPull)))
                    .containsExactly(erasedPull);
            assertThat(sources.suppressed(
                            workspace,
                            ItemKind.GITHUB_PULL_REQUEST_REVIEW,
                            List.of(reviewOfErasedPull, erasedReview, otherReview)))
                    .as("a review is withheld for its own author and for the author of its pull request")
                    .containsExactlyInAnyOrder(reviewOfErasedPull, erasedReview);
        });
    }

    @Test
    void shouldAnswerForNoWorkThatTheWorkspaceDoesNotHold() {
        inWorkspace(otherWorkspace, () -> {
            assertThat(sources.suppressed(otherWorkspace, ItemKind.GITHUB_ISSUE, List.of(erasedIssue)))
                    .isEmpty();
            assertThat(sources.suppressed(otherWorkspace, ItemKind.GITHUB_PULL_REQUEST, List.of(erasedPull)))
                    .isEmpty();
            assertThat(sources.suppressed(otherWorkspace, ItemKind.GITHUB_PULL_REQUEST_REVIEW, List.of(erasedReview)))
                    .isEmpty();
        });
    }

    @Test
    void shouldNotAcceptAnotherWorkspacesItemEvenWhenMonitoringTheSameRepository() {
        monitorRepositoryAt(
                otherWorkspace, providers.findById(provider).orElseThrow().getServerUrl());
        long elsewhere = workspace();
        monitorRepositoryAt(elsewhere, "https://" + UUID.randomUUID() + ".example.test");

        inWorkspace(workspace, () -> {
            assertThat(sources.suppressedItems(
                            workspace, item(otherIssue).kind(), List.of(item(erasedIssue), item(otherIssue))))
                    .containsExactly(item(erasedIssue).itemId());
        });
        inWorkspace(otherWorkspace, () -> {
            for (var selection : List.of(item(otherIssue), item(otherPull))) {
                var foreign = new ItemRef(otherWorkspace, selection.itemId(), selection.kind(), base + otherWorkspace);
                assertThat(sources.suppressedItems(otherWorkspace, selection.kind(), List.of(foreign)))
                        .as("a selection from another workspace must be withheld even if its author is visible")
                        .containsExactly(selection.itemId());
            }
        });
        inWorkspace(
                elsewhere,
                () -> assertThat(sources.suppressed(elsewhere, ItemKind.GITHUB_ISSUE, List.of(erasedIssue)))
                        .as("a repository with the same number at another server is another repository")
                        .isEmpty());
    }

    private void inWorkspace(long workspaceId, Runnable check) {
        OrganizationJobs.workspace(workspaceId).run(() -> transactions.executeWithoutResult(status -> check.run()));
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
                        "server_id",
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
                        "server_id",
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
        selections.put(id, StoredWorkFixtures.selectWork(workspace, root, id));
    }

    private void review(long id, long pull, long author) {
        seed.insert(
                "github.review",
                Map.of(
                        "id",
                        id,
                        "server_id",
                        provider,
                        "native_id",
                        id,
                        "pull_request_id",
                        pull,
                        "author_id",
                        author,
                        "state",
                        "APPROVED"));
        selections.put(id, StoredWorkFixtures.selectReview(workspace, item(pull).itemId(), id));
    }

    private ItemRef item(long nativeId) {
        return Objects.requireNonNull(selections.get(nativeId));
    }
}
