package de.tum.cit.aet.hephaestus.work.scm.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.RequestedReviewer;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.RequestedReviewer.ReviewState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaborator;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Hephaestus's workspace context queries against a real Postgres container. */
class ConversationContextQueryRepositoryIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private ConversationWorkQuery work;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private RepositoryToMonitorRepository repositoryToMonitorRepository;

    @Autowired
    private PullRequestRepository pullRequestRepository;

    @Autowired
    private IssueRepository issueRepository;

    @Autowired
    private PullRequestReviewRepository reviewRepository;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private JdbcTemplate jdbc;

    private Workspace workspace;
    private User user;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        workspace = new Workspace();
        workspace.setWorkspaceSlug("conversation-context-q");
        workspace.setDisplayName("Conversation Context Query Workspace");
        workspace.setAccountLogin("conversation-context-org");
        workspace.setAccountType(AccountType.ORG);
        workspace = workspaceRepository.save(workspace);

        IdentityProvider gitProvider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://gitlab.com")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.com")));

        user = new User();
        user.setNativeId(8_001L);
        user.setLogin("context-tester");
        user.setName("Context Tester");
        user.setAvatarUrl("https://example.com/a.png");
        user.setHtmlUrl("https://gitlab.com/context-tester");
        user.setType(User.Type.USER);
        user.setCreatedAt(Instant.now());
        user.setUpdatedAt(Instant.now());
        user.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        user = userRepository.save(user);
    }

    private void connectSource(Workspace scope, IntegrationKind kind, ConnectionConfig config) {
        Connection connection = connections.saveAndFlush(new Connection(scope.getId(), kind, config));
        ConnectionFixtures.connect(connectionLifecycle, connection);
    }

    /** Hephaestus counts a review request pending until its reviewer gives a verdict; a comment is not one. */
    @Nested
    class PendingReviewRequests {

        /** One provider's side of the tests: a monitored repository, the reader asked to review and the author. */
        private record Side(Workspace scope, Repository repository, User reader, User author) {}

        private final AtomicLong nativeIds = new AtomicLong(880_000);
        private Side gitLab;
        private Side gitHub;

        @BeforeEach
        void seedRepositories() {
            gitLab = side(
                    gitProviderRepository.findById(user.getProviderId()).orElseThrow(), "https://gitlab.com", user);
            IdentityProvider gitHubProvider = gitProviderRepository
                    .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                    .orElseGet(() -> gitProviderRepository.save(
                            new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
            gitHub = side(gitHubProvider, "https://github.com", person(gitHubProvider, "https://github.com", "reader"));
            connectSource(
                    gitLab.scope(),
                    IntegrationKind.GITLAB,
                    new GitLabConfig(
                            gitProviderRepository
                                    .findById(user.getProviderId())
                                    .orElseThrow()
                                    .getServerUrl(),
                            42L,
                            null));

            connectSource(
                    gitHub.scope(),
                    IntegrationKind.GITHUB,
                    new GitHubAppConfig(880_000L, gitHubProvider.getServerUrl()));
            listReader(gitLab);
            listReader(gitHub);
        }

        @Test
        void shouldCountARequestPendingUntilGitLabSaysTheReviewerGaveAVerdict() {
            PullRequest reRequested = asking(gitLab, ReviewState.UNREVIEWED);
            review(gitLab, reRequested, PullRequestReview.State.APPROVED, false);
            PullRequest started = asking(gitLab, ReviewState.REVIEW_STARTED);
            PullRequest withdrawn = asking(gitLab, ReviewState.UNAPPROVED);
            PullRequest approved = asking(gitLab, ReviewState.APPROVED);
            PullRequest sentBack = asking(gitLab, ReviewState.REQUESTED_CHANGES);
            PullRequest reviewed = asking(gitLab, ReviewState.REVIEWED);

            assertPending(gitLab, Set.of(reRequested, started, withdrawn, reviewed), Set.of(approved, sentBack));
        }

        @Test
        void shouldCountARequestPendingWhenGitLabStatedNothingAndTheReviewerGaveNoStandingVerdict() {
            PullRequest untouched = asking(gitLab, null);
            PullRequest commented = asking(gitLab, null);
            review(gitLab, commented, PullRequestReview.State.COMMENTED, false);
            PullRequest dismissed = asking(gitLab, null);
            review(gitLab, dismissed, PullRequestReview.State.APPROVED, true);
            PullRequest approved = asking(gitLab, null);
            review(gitLab, approved, PullRequestReview.State.APPROVED, false);
            PullRequest sentBack = asking(gitLab, null);
            review(gitLab, sentBack, PullRequestReview.State.CHANGES_REQUESTED, false);

            assertPending(gitLab, Set.of(untouched, commented, dismissed), Set.of(approved, sentBack));
        }

        @Test
        void shouldCountAGitHubRequestPendingWhenTheReviewerApprovedBeforeBeingAskedAgain() {
            PullRequest reRequested = asking(gitHub, null);
            review(gitHub, reRequested, PullRequestReview.State.APPROVED, false);

            assertPending(gitHub, Set.of(reRequested), Set.of());
        }

        @Test
        void shouldCountOnlyUnresolvedThreadsWithComments() {
            PullRequest pull = asking(gitHub, null);
            pull.setAuthor(gitHub.reader());
            pullRequestRepository.saveAndFlush(pull);
            long provider = pull.getProviderId();
            for (int i = 0; i < 2; i++) {
                long id = nativeIds.incrementAndGet();
                var thread = jdbc.queryForObject("""
                        INSERT INTO pull_request_review_thread(native_id,provider_id,pull_request_id,state)
                        VALUES (?,?,?,'UNRESOLVED') RETURNING id
                        """, Long.class, id, provider, pull.getId());
                if (i == 0) {
                    jdbc.update("""
                            INSERT INTO pull_request_review_comment(native_id,provider_id,pull_request_id,thread_id,line,original_line)
                            VALUES (?,?,?,?,1,1)
                            """, id, provider, pull.getId(), thread);
                }
            }

            Instant now = Instant.now();
            assertThat(work.fetchUserCounts(
                                    gitHub.scope().getId(),
                                    memberships.accountIdForUser(gitHub.reader().getId()),
                                    now.minus(Duration.ofDays(14)),
                                    now.minus(Duration.ofDays(7)),
                                    now)
                            .orElseThrow()
                            .unresolvedThreads())
                    .isEqualTo(1);
        }

        @Test
        void shouldCountAMergeByItsTimeAlsoWithoutTheFlag() {
            PullRequest merged = asking(gitLab, null);
            merged.setAuthor(gitLab.reader());
            merged.setState(Issue.State.CLOSED);
            merged.setMergedAt(Instant.now().minus(Duration.ofDays(1)));
            pullRequestRepository.save(merged);
            PullRequest closed = asking(gitLab, null);
            closed.setAuthor(gitLab.reader());
            closed.setState(Issue.State.CLOSED);
            closed.setClosedAt(Instant.now().minus(Duration.ofDays(1)));
            pullRequestRepository.save(closed);

            Instant now = Instant.now();
            assertThat(work.fetchUserCounts(
                                    gitLab.scope().getId(),
                                    memberships.accountIdForUser(gitLab.reader().getId()),
                                    now.minus(Duration.ofDays(14)),
                                    now.minus(Duration.ofDays(7)),
                                    now)
                            .orElseThrow()
                            .mergedThisWeek())
                    .isEqualTo(1);
        }

        @Test
        void shouldResolveAccountIdentitiesInsteadOfTreatingAccountIdsAsProviderActors() {
            var unlinked = accounts.saveAndFlush(new Account("No provider identity"));
            long unlinkedId = Objects.requireNonNull(unlinked.getId());
            PullRequest requested = asking(gitLab, ReviewState.UNREVIEWED);
            long accountId = memberships.accountIdForUser(gitLab.reader().getId());
            assertThat(work.findPendingReviewRequestPrs(gitLab.scope().getId(), accountId))
                    .filteredOn(row -> requested.getId().equals(row.id()))
                    .singleElement()
                    .extracting(ConversationWorkQuery.RequestedReview::repository)
                    .isEqualTo(gitLab.repository().getNameWithOwner());
            assertThatThrownBy(() ->
                            work.findPendingReviewRequestPrs(gitLab.scope().getId(), unlinkedId))
                    .isInstanceOf(NoSuchElementException.class);
            assertThatThrownBy(() ->
                            work.findPendingReviewRequestPrs(gitHub.scope().getId(), accountId))
                    .isInstanceOf(NoSuchElementException.class);
            var now = Instant.now();
            assertThat(work.reach(gitLab.scope().getId(), unlinkedId))
                    .isEqualTo(ConversationWorkQuery.Reach.NOT_LINKED);
            assertThat(work.fetchUserCounts(
                            gitLab.scope().getId(),
                            unlinkedId,
                            now.minus(Duration.ofDays(14)),
                            now.minus(Duration.ofDays(7)),
                            now))
                    .as("an account without a linked actor has unknown counts, not zero ones")
                    .isEmpty();
        }

        @Test
        void shouldListAssignedIssuesWithoutIncludingAssignedMergeRequests() {
            var issue = new Issue();
            long nativeId = nativeIds.incrementAndGet();
            issue.setNativeId(nativeId);
            issue.setProviderId(gitLab.repository().getProviderId());
            issue.setNumber((int) (nativeId % 100_000));
            issue.setTitle("Resolve the assigned issue");
            issue.setState(Issue.State.OPEN);
            issue.setRepository(gitLab.repository());
            issue.setAuthor(gitLab.author());
            issue.getAssignees().add(gitLab.reader());
            Instant opened = Instant.parse("2026-09-01T08:00:00Z");
            issue.setCreatedAt(opened);
            issue.setUpdatedAt(opened.plus(Duration.ofDays(2)));
            issue = issueRepository.saveAndFlush(issue);
            var mergeRequest = asking(gitLab, ReviewState.UNREVIEWED);
            mergeRequest.getAssignees().add(gitLab.reader());
            pullRequestRepository.saveAndFlush(mergeRequest);
            long accountId = memberships.accountIdForUser(gitLab.reader().getId());
            List<ConversationWorkQuery.AssignedIssue> assigned =
                    work.findAssignedOpenIssues(gitLab.scope().getId(), accountId);
            assertThat(assigned)
                    .extracting(ConversationWorkQuery.AssignedIssue::title)
                    .containsExactly("Resolve the assigned issue");
            ConversationWorkQuery.AssignedIssue row = assigned.getFirst();
            assertThat(row.id()).isEqualTo(issue.getId());
            assertThat(row.repository()).isEqualTo(gitLab.repository().getNameWithOwner());
            assertThat(row.createdAt()).isEqualTo(opened);
            assertThat(row.updatedAt()).isEqualTo(opened.plus(Duration.ofDays(2)));
            assertThat(row.labels()).isEmpty();
            assertThatThrownBy(() -> work.findAssignedOpenIssues(gitHub.scope().getId(), accountId))
                    .isInstanceOf(NoSuchElementException.class);
        }

        @Test
        void shouldLeaveOutADraftWhenItAsksForAReview() {
            PullRequest ready = asking(gitLab, ReviewState.UNREVIEWED);
            PullRequest drafted = asking(gitLab, ReviewState.UNREVIEWED);
            drafted.setDraft(true);
            pullRequestRepository.save(drafted);

            assertPending(gitLab, Set.of(ready), Set.of(drafted));
        }

        private void assertPending(Side side, Set<PullRequest> pending, Set<PullRequest> notPending) {
            long accountId = memberships.accountIdForUser(side.reader().getId());
            Set<Long> listed = work.findPendingReviewRequestPrs(side.scope().getId(), accountId).stream()
                    .map(row -> row.id())
                    .collect(Collectors.toSet());
            assertThat(listed)
                    .containsAll(pending.stream().map(PullRequest::getId).toList());
            assertThat(notPending).extracting(PullRequest::getId).noneMatch(listed::contains);
            Instant now = Instant.now();
            assertThat(work.fetchUserCounts(
                                    side.scope().getId(),
                                    accountId,
                                    now.minus(Duration.ofDays(14)),
                                    now.minus(Duration.ofDays(7)),
                                    now)
                            .orElseThrow()
                            .pendingReviewRequests())
                    .as("the count agrees with the list")
                    .isEqualTo(listed.size());
        }

        private Side side(IdentityProvider provider, String serverUrl, User reader) {
            Repository repository = new Repository();
            repository.setNativeId(nativeIds.incrementAndGet());
            repository.setProviderId(Objects.requireNonNull(provider.getId()));
            repository.setName("widgets");
            repository.setNameWithOwner("conversation-context-org/widgets-"
                    + provider.getType().name().toLowerCase(Locale.ROOT));
            repository.setHtmlUrl(serverUrl + "/" + repository.getNameWithOwner());
            repository.setVisibility(Repository.Visibility.PRIVATE);
            repository.setPrivate(true);
            repository.setDefaultBranch("main");
            repository = repositoryRepository.save(repository);
            Workspace scope = provider.getType() == IdentityProviderType.GITLAB
                    ? workspace
                    : workspaceRepository.save(WorkspaceTestFixtures.activeWorkspace("conversation-github-context"));
            RepositoryToMonitor monitor = new RepositoryToMonitor();
            monitor.setWorkspaceId(scope.getId());
            WorkspaceTestFixtures.bindMonitor(monitor, WorkspaceTestFixtures.sourceId(scope.getId()));
            monitor.setNameWithOwner(repository.getNameWithOwner());
            monitor.setNativeId(repository.getNativeId());
            repositoryToMonitorRepository.save(monitor);
            return new Side(scope, repository, reader, person(provider, serverUrl, "author"));
        }

        /** After the connection: a new connection ends every listing that came before it. */
        private void listReader(Side side) {
            WorkspaceTestFixtures.completeListing(
                    jdbc,
                    side.repository().getId(),
                    Duration.ZERO,
                    Map.of(side.reader().getId(), RepositoryCollaborator.Permission.WRITE));
        }

        private User person(IdentityProvider provider, String serverUrl, String login) {
            User person = new User();
            person.setNativeId(nativeIds.incrementAndGet());
            person.setLogin(login);
            person.setName(login);
            person.setAvatarUrl("https://example.com/" + login + ".png");
            person.setHtmlUrl(serverUrl + "/" + login);
            person.setType(User.Type.USER);
            person.setProviderId(Objects.requireNonNull(provider.getId()));
            return userRepository.save(person);
        }

        /** An open pull request by the side's author that lists its reader as reviewer in {@code state}. */
        private PullRequest asking(Side side, @Nullable ReviewState state) {
            Repository repository = side.repository();
            long nativeId = nativeIds.incrementAndGet();
            PullRequest work = new PullRequest();
            work.setNativeId(nativeId);
            work.setProviderId(repository.getProviderId());
            work.setNumber((int) (nativeId % 100_000));
            work.setTitle("Pull request " + nativeId);
            work.setState(Issue.State.OPEN);
            String path = gitProviderRepository
                                    .findById(repository.getProviderId())
                                    .orElseThrow()
                                    .getType()
                            == IdentityProviderType.GITLAB
                    ? "/-/merge_requests/"
                    : "/pull/";
            work.setHtmlUrl(repository.getHtmlUrl() + path + nativeId);
            work.setRepository(repository);
            work.setAuthor(side.author());
            work.setCreatedAt(Instant.now());
            PullRequest stored = pullRequestRepository.save(work);
            Map<User, RequestedReviewer.@Nullable ReviewState> reviewers = new HashMap<>();
            reviewers.put(side.reader(), state);
            stored.replaceRequestedReviewers(reviewers, Instant.now());
            return pullRequestRepository.save(stored);
        }

        private void review(Side side, PullRequest pullRequest, PullRequestReview.State state, boolean dismissed) {
            PullRequestReview review = new PullRequestReview();
            review.setNativeId(nativeIds.incrementAndGet());
            review.setProviderId(pullRequest.getProviderId());
            review.setState(state);
            review.setDismissed(dismissed);
            review.setPullRequest(pullRequest);
            review.setAuthor(side.reader());
            review.setSubmittedAt(Instant.now().minus(Duration.ofDays(1)));
            review.setHtmlUrl(pullRequest.getHtmlUrl() + "#review");
            reviewRepository.save(review);
        }
    }
}
