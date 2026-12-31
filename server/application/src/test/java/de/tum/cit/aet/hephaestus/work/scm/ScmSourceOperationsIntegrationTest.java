package de.tum.cit.aet.hephaestus.work.scm;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Place;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceQuery;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReaders.ReaderListing;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class ScmSourceOperationsIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private PullRequestRepository pulls;

    @Autowired
    private MergeRequestRepository mergeRequests;

    @Autowired
    private SyncTargetProvider sync;

    @Autowired
    private RepositoryReadAccess readers;

    @Autowired
    private ItemIndexService index;

    @Autowired
    private ScmItemService items;

    @Autowired
    private SourceOperations operations;

    @Autowired
    private PullRequestReviewThreadRepository threads;

    @Autowired
    private PullRequestReviewRepository reviews;

    @Autowired
    private PullRequestReviewCommentRepository comments;

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldCapturePrivateWorkOnlyForACurrentReader(IdentityProviderType type) {
        boolean gitlab = type == IdentityProviderType.GITLAB;
        var provider = gitlab ? ensureGitLabProvider() : ensureGitHubProvider();
        var author = person(provider, 872001, "author");
        var other = person(provider, 872002, "member");
        var workspace = createWorkspace("atlas", "Atlas", "atlas", AccountType.ORG, author);
        workspace.getFeatures().setPracticesEnabled(true);
        workspaces.saveAndFlush(workspace);
        ensureMembership(workspace, other, Membership.WorkspaceRole.MEMBER);
        connectActivitySource(workspace, provider);
        long space = workspace.getId();
        long connection = WorkspaceTestFixtures.sourceId(space);
        var place = StoredWorkFixtures.place(jdbc, provider, "atlas/maps", 872003L, "PRIVATE");
        if (gitlab) WorkspaceTestFixtures.enabledGitLabFeatures(jdbc, place.id());
        long connected = StoredWorkFixtures.connect(jdbc, space, connection, place);
        list(space, connected, place, Set.of(author.getNativeId()));
        long repo = place.id();
        var root = index.importRoot(new ItemRegistration(space, ScmItemEvents.REPOSITORY, repo, null), connection);
        String description = "Save the route in the URL and restore it when the map opens.";
        var change =
                StoredWorkFixtures.work(jdbc, place, true, 42, "Keep the selected route after a reload", description);
        StoredWorkFixtures.change(jdbc, change, Map.of("author_id", author.getId()));
        if (!gitlab) {
            var pull = checked(change.id(), "Route tests", "success", Instant.parse("2026-06-08T11:04:00Z"));
            inline(pull, author);
        }
        var item = index.upsert(new ItemRegistration(space, ScmItemEvents.PULL_REQUEST, change.id(), root.itemId()));
        String work = Long.toString(item.itemId());
        var allowed = new SourceOperations.Access(space, accountId(author), "review", "fixture", 1, "PERSONAL");
        var denied = new SourceOperations.Access(space, accountId(other), "review", "fixture", 1, "PERSONAL");
        assertThat(readers.proof(space, connection, repo, allowed.accountId())).isPresent();
        assertThat(readers.proof(space, connection, repo, denied.accountId())).isEmpty();
        String revision = items.currentVersion(item).orElseThrow().value();
        var snapshot = operations.capture(allowed, work, revision).orElseThrow();
        assertThat(snapshot.sections())
                .flatExtracting(SourceOperations.Section::entries)
                .extracting(SourceOperations.Entry::text)
                .contains(description);
        var admin = new SourceOperations.Access(space, allowed.accountId(), "calibration", "case", 1, "OPERATIONAL");
        var saved = operations.captureCase(admin, work, revision).orElseThrow();
        var paths = snapshot.sections().stream()
                .flatMap(section -> section.entries().stream())
                .map(SourceOperations.Entry::path)
                .toList();
        if (gitlab) assertThat(paths).contains("item/description.md");
        else assertThat(paths).contains("item/record.json", "item/checks.json", "item/comments/872006.json");
        assertThat(operations.permits(allowed, work, revision, snapshot.dependencies()))
                .isTrue();
        var refused = operations.capture(denied, work, revision);
        assertThat(refused).isEmpty();
        assertThat(operations.permits(denied, work, revision, snapshot.dependencies()))
                .isFalse();

        // A review takes minutes. People go on talking, a check finishes and the list of readers is confirmed again.
        var finished = Instant.parse("2026-06-08T11:20:00Z");
        if (gitlab) {
            var later = mergeRequests.findById(change.id()).orElseThrow();
            later.observeHeadPipeline(Objects.requireNonNull(later.getHeadSha()), "FAILED", finished);
            mergeRequests.saveAndFlush(later);
        } else checked(change.id(), "Map tests", "failure", finished);
        StoredWorkFixtures.change(jdbc, change, Map.of("updated_at", Timestamp.from(finished)));
        StoredWorkFixtures.message(jdbc, change, author.getId(), "The reload test covers this.", finished);
        list(space, connected, place, Set.of(author.getNativeId()));
        assertThat(operations.permits(allowed, work, revision, snapshot.dependencies()))
                .isTrue();
        assertThat(operations.permits(denied, work, revision, snapshot.dependencies()))
                .isFalse();
        assertThat(operations.capture(allowed, work, revision).orElseThrow().sections())
                .flatExtracting(SourceOperations.Section::entries)
                .extracting(SourceOperations.Entry::text)
                .anyMatch(text -> text.contains("The reload test covers this."));

        list(space, connected, place, Set.of());
        assertThat(operations.permits(allowed, work, revision, snapshot.dependencies()))
                .isFalse();
        assertThat(operations.capture(allowed, work, revision)).isEmpty();
        assertThat(operations.permitsCase(admin, work, saved.accounts(), saved.dependencies()))
                .isFalse();

        // A saved case keeps its version while the work goes on. Access that ended ends the use of the case.
        list(monitor, Set.of(author.getNativeId()));
        later = pulls.findById(pull.getId()).orElseThrow();
        later.setBody("The description says more now.");
        pulls.saveAndFlush(later);
        assertThat(items.currentVersion(item).orElseThrow().value()).isNotEqualTo(revision);
        assertThat(operations.permits(allowed, work, revision, snapshot.dependencies()))
                .isFalse();
        assertThat(operations.permitsCase(admin, work, saved.accounts(), saved.dependencies()))
                .isTrue();
        assertThat(operations.permitsCase(
                        new SourceOperations.Access(space, denied.accountId(), "calibration", "case", 1, "OPERATIONAL"),
                        work,
                        saved.accounts(),
                        saved.dependencies()))
                .isFalse();
        list(monitor, Set.of());
        assertThat(operations.permitsCase(admin, work, saved.accounts(), saved.dependencies()))
                .isFalse();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldGiveAReviewOfAnIssueItsCommentsAlsoWhenItHasNone(IdentityProviderType type) {
        boolean gitlab = type == IdentityProviderType.GITLAB;
        var provider = gitlab ? ensureGitLabProvider() : ensureGitHubProvider();
        var author = person(provider, 872001, "author");
        var other = person(provider, 872002, "member");
        var workspace = createWorkspace("atlas", "Atlas", "atlas", AccountType.ORG, author);
        workspace.getFeatures().setPracticesEnabled(true);
        workspaces.saveAndFlush(workspace);
        connectActivitySource(workspace, provider);
        long space = workspace.getId();
        var repository = repository(provider);
        if (gitlab) WorkspaceTestFixtures.enabledGitLabFeatures(jdbc, repository.getId());
        list(
                monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                        workspace, repository.getNameWithOwner(), repository.getNativeId())),
                Set.of(author.getNativeId()));
        var root = index.importRoot(
                new ItemRegistration(space, ScmItemEvents.REPOSITORY, Objects.requireNonNull(repository.getId()), null),
                WorkspaceTestFixtures.sourceId(space));
        var issue = issue(author, repository);
        var item = index.upsert(new ItemRegistration(space, ScmItemEvents.ISSUE, issue.getId(), root.itemId()));
        String work = Long.toString(item.itemId());
        var access = new SourceOperations.Access(space, accountId(author), "review", "fixture", 1, "PERSONAL");

        var silent = operations
                .capture(access, work, items.currentVersion(item).orElseThrow().value())
                .orElseThrow();
        assertThat(discussion(silent).status()).isEqualTo("complete");
        assertThat(discussion(silent).entries()).isEmpty();

        var reply = new IssueComment();
        reply.setNativeId(872009L);
        reply.setProviderId(issue.getProviderId());
        reply.setIssue(issue);
        reply.setAuthor(other);
        reply.setBody("The export holds every route now.");
        reply.setHtmlUrl(issue.getHtmlUrl() + "#note_872009");
        reply.setCreatedAt(Instant.parse("2026-06-08T11:20:00Z"));
        generalComments.saveAndFlush(reply);
        issue.setCommentsCount(1);
        issues.saveAndFlush(issue);
        String revision = items.currentVersion(item).orElseThrow().value();
        var answered = operations.capture(access, work, revision).orElseThrow();
        assertThat(discussion(answered).status()).isEqualTo("complete");
        assertThat(discussion(answered).entries())
                .singleElement()
                .satisfies(entry -> assertThat(entry.text()).contains("The export holds every route now."));
        assertThat(answered.dependencies()).contains(CommentErasure.generalKey(space, item.itemId(), 872009L));
        assertThat(operations.permits(access, work, revision, answered.dependencies()))
                .isTrue();

        assertThat(answered.accounts()).contains(accountId(other));
        // A deleted comment names its copies through this lookup and the key above.
        assertThat(itemSources.commentItems(repository.getId(), type.name(), issue.getId(), false))
                .singleElement()
                .satisfies(copy -> assertThat(copy.getItemId()).isEqualTo(item.itemId()));

        // Another workspace of the same person does not see the issue.
        var neighbour = createWorkspace("borealis", "Borealis", "borealis", AccountType.ORG, author);
        neighbour.getFeatures().setPracticesEnabled(true);
        workspaces.saveAndFlush(neighbour);
        var elsewhere =
                new SourceOperations.Access(neighbour.getId(), accountId(author), "review", "fixture", 1, "PERSONAL");
        assertThat(operations.capture(elsewhere, work, revision)).isEmpty();
        assertThat(operations.permits(elsewhere, work, revision, answered.dependencies()))
                .isFalse();

        // A person who declined takes the words away. The review must not take the rest for the whole discussion.
        jdbc.update("UPDATE account SET ai_choice='NO_AI', ai_choice_at=now() WHERE id=?", accountId(other));
        var partial = operations
                .capture(access, work, items.currentVersion(item).orElseThrow().value())
                .orElseThrow();
        assertThat(discussion(partial).status()).isEqualTo("partial");
        assertThat(discussion(partial).entries()).isEmpty();
    }

    private static SourceOperations.Section discussion(SourceOperations.Snapshot snapshot) {
        return snapshot.sections().stream()
                .filter(section -> section.scope().equals("discussion"))
                .findFirst()
                .orElseThrow();
    }

    private Issue issue(User author, Repository repository) {
        var issue = new Issue();
        issue.setNativeId(872008L);
        issue.setProviderId(repository.getProviderId());
        issue.setNumber(43);
        issue.setTitle("Export every route");
        issue.setBody("The export must hold every saved route.");
        issue.setState(Issue.State.OPEN);
        issue.setHtmlUrl(repository.getHtmlUrl() + "/issues/43");
        issue.setRepository(repository);
        issue.setAuthor(author);
        issue.setCreatedAt(Instant.parse("2026-06-08T11:00:00Z"));
        issue.setUpdatedAt(issue.getCreatedAt());
        issue.setCommentsCount(0);
        issues.saveAndFlush(issue);
        // Only the read of the discussion writes this column, so the entity cannot store it.
        jdbc.update("UPDATE issue SET discussion_unstored_notes='NONE' WHERE id=?", issue.getId());
        return issue;
    }

    private User person(IdentityProvider provider, long id, String login) {
        var user = userRepository.saveAndFlush(TestUserFactory.createUser(id, login, provider));
        TestUserFactory.ensureAccountForUser(accountRepository, identities, user);
        jdbc.update("UPDATE account SET ai_choice='CLOUD', ai_choice_at=now() WHERE id=?", accountId(user));
        return user;
    }

    private void list(long workspace, long connected, Place place, Set<Long> readers) {
        sync.recordRepositoryReaders(
                sync.beginReadersProof(workspace, connected, place.nativeId(), place.providerId()),
                new ReaderListing.Listed(readers));
    }

    private PullRequest checked(long id, String name, String conclusion, Instant finished) {
        var pull = pulls.findById(id).orElseThrow();
        pull.observeHeadCheckRuns(new HeadCheckRuns(
                Objects.requireNonNull(pull.getHeadRefOid()),
                List.of(new HeadCheckRuns.Run(name, null, conclusion, true, null, finished.minusSeconds(90), finished)),
                true,
                finished,
                null));
        return pulls.saveAndFlush(pull);
    }

    private void inline(PullRequest pull, User author) {
        var thread = new PullRequestReviewThread();
        thread.setNativeId(872005L);
        thread.setProviderId(pull.getProviderId());
        thread.setNodeId("route-thread");
        thread.setPullRequest(pull);
        var comment = new PullRequestReviewComment();
        comment.setNativeId(872006L);
        comment.setProviderId(pull.getProviderId());
        comment.setPullRequest(pull);
        comment.setThread(threads.saveAndFlush(thread));
        comment.setAuthor(author);
        comment.setPath("src/routes.ts");
        comment.setLine(18);
        comment.setSide(PullRequestReviewComment.Side.RIGHT);
        comment.setCommitId(pull.getHeadRefOid());
        comment.setBody("An unknown route opens the default map.");
        comment.setCreatedAt(Instant.parse("2026-06-08T11:05:00Z"));
        comment.setHtmlUrl(pull.getHtmlUrl() + "#discussion_r872006");
        var submitted = new PullRequestReview();
        submitted.setProviderId(pull.getProviderId());
        submitted.setNativeId(872007L);
        submitted.setPullRequest(pull);
        submitted.setAuthor(author);
        submitted.setState(PullRequestReview.State.COMMENTED);
        submitted.setSubmittedAt(comment.getCreatedAt());
        comment.setReview(reviews.saveAndFlush(submitted));
        comments.saveAndFlush(comment);
    }
}
