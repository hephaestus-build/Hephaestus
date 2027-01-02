package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.subissue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredIssue;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHSubIssuesSummary;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.math.BigInteger;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** Exercises the native page processor against committed provider-qualified repository identities. */
class GitHubSubIssueReconciliationIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    private long workspace;

    @Autowired
    private GitHubSubIssueSyncService service;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private IssueRepository issues;

    @Autowired
    private StoredWorkReader storedWork;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private SharedEventRecorder publications;

    @Test
    void shouldSkipAnUnmirroredGitHubParentWhenOnlyGitLabHasItsPathAndNumber() {
        var github = IdentityProviderFixtures.gitHub(providers);
        var gitlab = providers.save(new IdentityProvider(
                IdentityProviderType.GITLAB, "https://" + UUID.randomUUID() + ".gitlab.example.test"));
        long nativeId =
                1_000_000_000L + Integer.toUnsignedLong(UUID.randomUUID().hashCode()) * 10;
        var current = repository(github, nativeId + 1, "identity-" + UUID.randomUUID() + "/children");
        var parentPath = "identity-" + UUID.randomUUID() + "/parent";
        var foreignRepository = repository(gitlab, nativeId + 2, parentPath);
        var foreignParent = issue(foreignRepository, nativeId + 3, 19);
        var child = issue(current, nativeId + 4, 20);
        var allowedParent = issue(current, nativeId + 5, 21);
        var allowedChild = issue(current, nativeId + 6, 22);
        assertThat(parentId(child)).isEmpty();
        assertThat(parentId(allowedChild)).isEmpty();
        assertThat(repositories.findByNameWithOwnerAndServerId(parentPath, Objects.requireNonNull(github.getId())))
                .isEmpty();

        var childNode = node(child, current.getNameWithOwner());
        childNode.setParent(node(foreignParent, parentPath));
        var allowedChildNode = node(allowedChild, current.getNameWithOwner());
        allowedChildNode.setParent(node(allowedParent, current.getNameWithOwner()));
        var page = List.of(childNode, allowedChildNode);

        int linked = page(current, page);

        assertSoftly(softly -> {
            softly.assertThat(parentId(child)).isEmpty();
            softly.assertThat(parentId(allowedChild)).contains(allowedParent.getId());
            softly.assertThat(linked).isEqualTo(1);
        });

        // A missing destination cannot displace the last parent this connection could read.
        StoredWorkFixtures.parent(workspace, child.getId(), allowedParent.getId());
        int unresolved = page(current, page);

        assertThat(parentId(child)).contains(allowedParent.getId());
        assertThat(unresolved).isZero();

        var unreadableParent = new GHIssue();
        unreadableParent.setFullDatabaseId(BigInteger.valueOf(Objects.requireNonNull(foreignParent.getNativeId())));
        unreadableParent.setNumber(foreignParent.getNumber());
        childNode.setParent(unreadableParent);
        int unreadable = page(current, page);

        assertThat(parentId(child)).contains(allowedParent.getId());
        assertThat(unreadable).isZero();

        childNode.setParent(node(foreignParent, parentPath));
        var mirroredRepository = repository(github, foreignRepository.getNativeId(), parentPath);
        var mirroredParent = issue(mirroredRepository, foreignParent.getNativeId(), foreignParent.getNumber());

        int recovered = page(current, page);

        assertThat(parentId(child)).contains(mirroredParent.getId());
        assertThat(parentId(allowedChild)).contains(allowedParent.getId());
        assertThat(recovered).isEqualTo(1);
    }

    /** A changed evidence version ends the results of the issue, and a sync starts no review that replaces them. */
    @Test
    void shouldKeepTheEvidenceOfAParentWhenOnlyTheSourceOfTheSameCountsWouldChange() {
        var github = IdentityProviderFixtures.gitHub(providers);
        long nativeId =
                1_000_000_000L + Integer.toUnsignedLong(UUID.randomUUID().hashCode()) * 10;
        var repository = repository(github, nativeId + 1, "progress-" + UUID.randomUUID() + "/target");
        var parent = issue(repository, nativeId + 2, 7);
        var closed = childOf(parent, issue(repository, nativeId + 3, 8), GitHubWork.State.CLOSED);
        var open = childOf(parent, issue(repository, nativeId + 4, 9), GitHubWork.State.OPEN);
        store(parent, 2, 0);

        // The hook of the closed child: the stored summary no longer counts right, so the stored children do.
        OrganizationJobs.workspace(workspace).run(() -> service.invalidateParentCompletionOf(closed.getId()));
        assertThat(progress(parent)).isEqualTo(new StoredIssue.Children(2L, 1L, "children"));

        sync(repository, summary(parent, repository, 2, 1));
        assertThat(progress(parent)).isEqualTo(new StoredIssue.Children(2L, 1L, "children"));
        assertThat(updatesOf(parent)).isEmpty();

        // Different counts are a change, and from then on the summary of GitHub is what is stored.
        sync(repository, summary(parent, repository, 2, 2));
        assertThat(progress(parent)).isEqualTo(new StoredIssue.Children(2L, 2L, "provider"));
        assertThat(updatesOf(parent))
                .hasSize(1)
                .allSatisfy(update ->
                        assertThat(update.actedAt()).as("GitHub gives no time").isNull());

        // A child hook that arrives after the sync already counted it changes nothing.
        childOf(parent, open, GitHubWork.State.CLOSED);
        OrganizationJobs.workspace(workspace).run(() -> service.invalidateParentCompletionOf(open.getId()));
        assertThat(progress(parent)).isEqualTo(new StoredIssue.Children(2L, 2L, "provider"));
    }

    @Test
    void shouldKeepTheSummaryOfAParentWhenASyncFindsTheLinkThatItAlreadyCounts() {
        var github = IdentityProviderFixtures.gitHub(providers);
        long nativeId =
                1_000_000_000L + Integer.toUnsignedLong(UUID.randomUUID().hashCode()) * 10;
        var repository = repository(github, nativeId + 1, "progress-" + UUID.randomUUID() + "/target");
        var parent = issue(repository, nativeId + 2, 7);
        childOf(parent, issue(repository, nativeId + 3, 8), GitHubWork.State.CLOSED);
        var unlinked = issue(repository, nativeId + 4, 9);
        store(parent, 2, 1);
        var child = node(unlinked, repository.getNameWithOwner());
        child.setParent(node(parent, repository.getNameWithOwner()));

        sync(repository, child, summary(parent, repository, 2, 1));

        assertThat(parentId(unlinked)).contains(parent.getId());
        assertThat(progress(parent)).isEqualTo(new StoredIssue.Children(2L, 1L, "provider"));
    }

    @Test
    void shouldStoreThatAnIssueHasNoSubIssuesWhenOnlyGitHubCanSaySo() {
        var github = IdentityProviderFixtures.gitHub(providers);
        long nativeId =
                1_000_000_000L + Integer.toUnsignedLong(UUID.randomUUID().hashCode()) * 10;
        var repository = repository(github, nativeId + 1, "progress-" + UUID.randomUUID() + "/target");
        var alone = issue(repository, nativeId + 2, 7);

        sync(repository, summary(alone, repository, 0, 0));

        assertThat(progress(alone)).isEqualTo(new StoredIssue.Children(0L, 0L, "provider"));
    }

    @Test
    void shouldReadAPageInTheSameNumberOfStatementsWhenItHoldsMoreIssuesWithoutAParent(
            @Autowired SqlStatementCounter statements) {
        var github = IdentityProviderFixtures.gitHub(providers);
        long nativeId =
                1_000_000_000L + Integer.toUnsignedLong(UUID.randomUUID().hashCode()) * 100;
        var repository = repository(github, nativeId + 1, "cost-" + UUID.randomUUID() + "/target");
        var nodes = new ArrayList<GHIssue>();
        for (int number = 1; number <= 12; number++)
            nodes.add(node(issue(repository, nativeId + 1 + number, number), repository.getNameWithOwner()));

        var few = statements.measure(() -> page(repository, nodes.subList(0, 2)));
        var many = statements.measure(() -> page(repository, nodes));

        assertThat(few.statements()).isPositive();
        assertThat(many.statements()).as(() -> String.join("\n", many.sql())).isEqualTo(few.statements());
    }

    private Issue childOf(Issue parent, Issue child, GitHubWork.State state) {
        StoredWorkFixtures.parent(workspace, child.getId(), parent.getId());
        child.setState(state);
        return issues.saveAndFlush(child);
    }

    private void store(Issue parent, int total, int completed) {
        parent.setSubIssuesTotal(total);
        parent.setSubIssuesCompleted(completed);
        issues.saveAndFlush(parent);
    }

    private static GHIssue summary(Issue issue, Repository repository, int total, int completed) {
        var summary = new GHSubIssuesSummary();
        summary.setTotal(total);
        summary.setCompleted(completed);
        var node = node(issue, repository.getNameWithOwner());
        node.setSubIssuesSummary(summary);
        return node;
    }

    private void sync(Repository repository, GHIssue... nodes) {
        page(repository, List.of(nodes));
    }

    /** The counts that a review reads. */
    private StoredIssue.@Nullable Children progress(Issue parent) {
        long id = Objects.requireNonNull(parent.getId());
        return Objects.requireNonNull(OrganizationJobs.workspace(workspace)
                        .call(() -> transactions.execute(
                                status -> storedWork.issue(id).orElseThrow())))
                .children();
    }

    private List<ScmDomainEvent.IssueUpdated> updatesOf(Issue parent) {
        return publications.stream(
                        ScmDomainEvent.IssueUpdated.class,
                        event -> event.issue().id(),
                        parent.getId())
                .toList();
    }

    private Optional<Long> parentId(Issue issue) {
        return StoredWorkFixtures.parentId(workspace, issue.getId());
    }

    private int page(Repository repository, List<GHIssue> nodes) {
        return OrganizationJobs.workspace(workspace)
                .call(() -> Objects.requireNonNull(
                        transactions.execute(status -> service.processIssueNodes(nodes, repository, workspace))));
    }

    private Repository repository(IdentityProvider provider, long nativeId, String path) {
        var created = new Repository();
        created.setServerId(Objects.requireNonNull(provider.getId()));
        created.setNativeId(nativeId);
        created.setName(path.substring(path.lastIndexOf('/') + 1));
        created.setNameWithOwner(path);
        created.setHtmlUrl(provider.getServerUrl() + "/" + path);
        created.setVisibility(Repository.Visibility.PRIVATE);
        var saved = repositories.saveAndFlush(created);
        if (provider.getType() == IdentityProviderType.GITHUB) {
            if (workspace == 0) {
                long installation = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
                var builder =
                        WorkspaceTestFixtures.installationWorkspace(installation, path.substring(0, path.indexOf('/')));
                workspace = WorkspaceTestFixtures.persistInstallationWorkspace(
                                workspaces, connections, builder, installation)
                        .getId();
            }
            StoredWorkFixtures.connectRepository(workspace, saved);
        }
        return saved;
    }

    private Issue issue(Repository repository, long nativeId, int number) {
        var created = new Issue();
        created.setServerId(repository.getServerId());
        created.setNativeId(nativeId);
        created.setRepository(repository);
        created.setNumber(number);
        created.setTitle("Issue " + number);
        created.setState(GitHubWork.State.OPEN);
        created.setUpdatedAt(Instant.now());
        return issues.save(created);
    }

    private static GHIssue node(Issue issue, String repositoryPath) {
        var node = new GHIssue();
        node.setFullDatabaseId(BigInteger.valueOf(Objects.requireNonNull(issue.getNativeId())));
        node.setNumber(issue.getNumber());
        var repository = new GHRepository();
        repository.setNameWithOwner(repositoryPath);
        node.setRepository(repository);
        return node;
    }
}
