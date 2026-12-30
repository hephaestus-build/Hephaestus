package de.tum.cit.aet.hephaestus.work.scm.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountSummaryQuery;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.mentor.context.providers.conversation.UserContentSource;
import de.tum.cit.aet.hephaestus.mentor.context.providers.conversation.WorkspaceContentSource;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ContentSource;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextPaths;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest.Access;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.Commit;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitFileChange;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.AuthorAssociation;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue.UnstoredNotes;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.RequestedReviewer;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaborator;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.workspace.settings.WorkspaceTeamRepositorySettings;
import de.tum.cit.aet.hephaestus.work.scm.workspace.settings.WorkspaceTeamRepositorySettingsRepository;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.interceptor.BeanFactoryTransactionAttributeSourceAdvisor;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The developer's own work as Hephaestus reads it from the stored copy: the change behind a pull request, an issue they own,
 * and their dated activity — each read only inside monitored repositories on the connected instance that no team
 * hides from contributions. The developer is an account; its provider identities decide which work is theirs.
 */
class ConversationWorkContextIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String INSTANCE = "https://gitlab.context.example";

    @Autowired
    private ApplicationContext context;

    @Autowired
    private AccountSummaryQuery accounts;

    @Autowired
    private ConversationWorkQuery workQuery;

    @Autowired
    private MergeReadinessContentSource mergeReadiness;

    @Autowired
    private IssueDetailSource issueDetail;

    @Autowired
    private ActivityContentSource activity;

    @Autowired
    private RecentAuthoredWorkContentSource recentAuthoredWork;

    @Autowired
    private WorkspaceContentSource workspaceContext;

    @Autowired
    private UserContentSource userContext;

    @Autowired
    private IdentityRepository identityRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private RepositoryToMonitorRepository monitorRepository;

    @Autowired
    private PullRequestRepository pullRequestRepository;

    @Autowired
    private PullRequestReviewRepository reviewRepository;

    @Autowired
    private IssueRepository issueRepository;

    @Autowired
    private IssueCommentRepository commentRepository;

    @Autowired
    private CommitRepository commitRepository;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private TeamRepository teamRepository;

    @Autowired
    private WorkspaceTeamRepositorySettingsRepository teamRepositorySettings;

    private final AtomicLong nativeIds = new AtomicLong(140_000);
    private final Instant yesterday = Instant.now().minus(Duration.ofDays(1)).truncatedTo(ChronoUnit.SECONDS);

    private IdentityProvider instance;
    private Workspace workspace;
    private Repository course;
    private Repository hidden;
    private User student;
    private User tutor;

    @BeforeEach
    void setUp() {
        instance = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, INSTANCE)
                .orElseGet(
                        () -> gitProviderRepository.save(new IdentityProvider(IdentityProviderType.GITLAB, INSTANCE)));
        student = userRepository.save(TestUserFactory.createUser(nativeIds.incrementAndGet(), "learner", instance));
        tutor = userRepository.save(TestUserFactory.createUser(nativeIds.incrementAndGet(), "coach", instance));
        workspace = createWorkspace("work-context", "Work context", "work-context", AccountType.ORG, student);
        Connection connection =
                new Connection(workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(INSTANCE, 42L, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connectionRepository.saveAndFlush(connection);
        course = monitored("context/course");
        hidden = monitored("context/hidden");
        hide(hidden);
    }

    @Test
    void shouldGiveThePullRequestsReviewersCommitsAndFileTotalsAndSayWhenFilesWereNotCaptured() {
        PullRequest pr = pullRequest(course, 3, student);
        User mentor = userRepository.save(TestUserFactory.createUser(nativeIds.incrementAndGet(), "mentor", instance));
        Map<User, RequestedReviewer.@Nullable ReviewState> reviewers = new HashMap<>();
        reviewers.put(tutor, RequestedReviewer.ReviewState.UNREVIEWED);
        reviewers.put(mentor, RequestedReviewer.ReviewState.APPROVED);
        pr.replaceRequestedReviewers(reviewers, yesterday);
        pr.setCommits(2);
        pr = pullRequestRepository.save(pr);
        Commit first = commit(course, student, "Add the parser", yesterday.minusSeconds(60), pr);
        first.setGitDetailsCapturedAt(yesterday);
        first.getFileChanges().add(fileChange(first, "src/Parser.java", 40, 2));
        first.getFileChanges().add(fileChange(first, "README.md", 3, 0));
        commitRepository.save(first);
        commit(course, student, "Fix the parser test", yesterday, pr);
        PullRequest bare = pullRequest(course, 4, student);
        bare.setCommits(1);
        bare = pullRequestRepository.save(bare);
        commit(course, student, "Start the feature", yesterday, bare);

        JsonNode change = inspect(pr);
        JsonNode uncaptured = inspect(bare);

        assertThat(change.path("repository").asString()).isEqualTo("context/course");
        assertThat(change.path("createdAt").asString()).isEqualTo(yesterday.toString());
        assertThat(change.path("requestedReviewers")
                        .valueStream()
                        .map(r -> r.path("login").asString() + " "
                                + r.path("awaitingVerdict").asBoolean()))
                .containsExactly("coach true", "mentor false");
        assertThat(change.path("commits")
                        .valueStream()
                        .map(c -> c.path("headline").asString()))
                .containsExactly("Add the parser", "Fix the parser test");
        assertThat(change.path("commits").get(0).path("url").asString())
                .isEqualTo(first.getHtmlUrl())
                .startsWith(INSTANCE + "/context/course/-/commit/");
        assertThat(change.path("files")
                        .valueStream()
                        .map(f -> f.path("path").asString() + " +"
                                + f.path("additions").asInt() + " -"
                                + f.path("deletions").asInt()))
                .containsExactlyInAnyOrder("src/Parser.java +40 -2", "README.md +3 -0");
        assertThat(change.path("filesCoverage").asString())
                .as("one of the two commits has no captured file changes")
                .isEqualTo("PARTIAL");
        assertThat(uncaptured.path("files")).isEmpty();
        assertThat(uncaptured.path("filesCoverage").asString()).isEqualTo("NOT_CAPTURED");
    }

    @Test
    void shouldGiveNoCountAndNoWholeFileListWhileTheCountsOfAPullRequestAreUnknown() {
        PullRequest pr = pullRequest(course, 5, student);
        Commit commit = commit(course, student, "Add the parser", yesterday, pr);
        commit.setGitDetailsCapturedAt(yesterday);
        commit.getFileChanges().add(fileChange(commit, "src/Parser.java", 40, 2));
        commitRepository.save(commit);

        JsonNode unknown = inspect(pr);
        pr.setReadWholeAt(yesterday);
        pr.setCommits(1);
        pr.setChangedFiles(1);
        pullRequestRepository.save(pr);
        JsonNode known = inspect(pr);

        assertThat(unknown.path("files")).hasSize(1);
        assertThat(unknown.has("commitsOnProvider")).isFalse();
        assertThat(unknown.has("changedFilesOnProvider")).isFalse();
        assertThat(unknown.path("filesCoverage").asString()).isEqualTo("PARTIAL");
        assertThat(known.path("commitsOnProvider").asInt()).isEqualTo(1);
        assertThat(known.path("changedFilesOnProvider").asInt()).isEqualTo(1);
        assertThat(known.path("filesCoverage").asString()).isEqualTo("COMPLETE");
    }

    @Test
    void shouldSayWhetherClosedWorkIsMergedOnlyWhenThatIsStored() {
        PullRequest commentedOnly = pullRequest(course, 6, student);
        commentedOnly.setState(PullRequest.State.CLOSED);
        commentedOnly = pullRequestRepository.save(commentedOnly);
        PullRequest merged = pullRequest(course, 7, student);
        merged.setState(PullRequest.State.CLOSED);
        merged.setMergedAt(yesterday);
        merged = pullRequestRepository.save(merged);

        assertThat(inspect(commentedOnly).has("isMerged")).isFalse();
        assertThat(inspect(merged).path("isMerged").asBoolean()).isTrue();
    }

    @Test
    void shouldGiveAnAssignedIssueWithItsDiscussionAndNoIssueTheDeveloperDoesNotOwnOrCannotSee() {
        Issue assigned = issue(course, 11, tutor, "Write the setup guide.");
        assigned.addAssignee(student);
        assigned = issueRepository.save(assigned);
        comment(assigned, tutor, "Start with the install steps.");
        Issue others = issue(course, 12, tutor, "Someone else's task.");
        Issue inHiddenRepository = issue(hidden, 13, student, "Hidden work.");

        JsonNode found = issueDetail
                .read(
                        workspace.getId(),
                        accountId(student),
                        IssueDetailSource.resourceOf(assigned.getId()),
                        ConversationContextRequest.Sources.NONE)
                .orElseThrow();

        JsonNode issue = found.path("issue");
        assertThat(issue.path("number").asInt()).isEqualTo(11);
        assertThat(issue.path("developerRelation").valueStream().map(JsonNode::asString))
                .containsExactly("ASSIGNEE");
        assertThat(issue.path("body").asString()).isEqualTo("Write the setup guide.");
        assertThat(issue.path("commentsTotal").isNull()).isTrue();
        assertThat(issue.path("commentsStatus").asString()).isEqualTo("PARTIAL");
        assertThat(issue.path("comments").get(0).path("body").asString()).isEqualTo("Start with the install steps.");
        assertThat(issue.path("comments").get(0).path("url").asString()).startsWith(assigned.getHtmlUrl() + "#note_");
        for (Issue unreadable : List.of(others, inHiddenRepository)) {
            assertThat(issueDetail
                            .inspect(workspace.getId(), accountId(student), unreadable.getId())
                            .path("status")
                            .asString())
                    .as("issue #%d", unreadable.getNumber())
                    .isEqualTo("NOT_FOUND");
        }
    }

    @ParameterizedTest
    @NullSource
    @EnumSource(
            value = UnstoredNotes.class,
            names = {"INTERNAL", "REFUSED"})
    void shouldKeepLinkedIssueCommentsPartialWithoutProofOfStorage(@Nullable UnstoredNotes notes) {
        var work = issue(course, 14, student, "Work");
        work.setCommentsCount(0);
        issueRepository.saveAndFlush(work);
        if (notes != null)
            assertThat(issueRepository.recordIssueDiscussion(workspace.getId(), work.getId(), 0, 0, notes, null))
                    .isOne();
        var detail = issueDetail
                .inspect(workspace.getId(), accountId(student), work.getId())
                .path("issue");
        assertThat(detail.path("commentsStatus").asString()).isEqualTo("PARTIAL");
    }

    @Test
    void shouldDistinguishKnownEmptyIssueCommentsFromAStoredCountGap() {
        var work = issue(course, 14, student, "Work");
        work.setCommentsCount(0);
        issueRepository.saveAndFlush(work);
        assertThat(issueRepository.recordIssueDiscussion(
                        workspace.getId(), work.getId(), 0, 0, UnstoredNotes.NONE, null))
                .isOne();
        var empty = issueDetail
                .inspect(workspace.getId(), accountId(student), work.getId())
                .path("issue");
        assertThat(empty.path("commentsStatus").asString()).isEqualTo("COMPLETE");
        assertThat(empty.path("commentsTotal").asInt()).isZero();

        work.setCommentsCount(1);
        issueRepository.saveAndFlush(work);
        var gap = issueDetail
                .inspect(workspace.getId(), accountId(student), work.getId())
                .path("issue");
        assertThat(gap.path("commentsStatus").asString()).isEqualTo("PARTIAL");
        assertThat(gap.path("commentsTotal").asInt()).isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource({"2, true", "3, false"})
    void shouldCountClosedSubIssuesOnlyWhenEveryChildOfTheIssueIsStored(int total, boolean known) {
        var parent = issue(course, 14, student, "Work");
        parent.setSubIssuesTotal(total);
        issueRepository.saveAndFlush(parent);
        for (int number : List.of(15, 16)) {
            var child = issue(course, number, student, "Part");
            child.setParentIssue(parent);
            if (number == 15) child.setState(Issue.State.CLOSED);
            issueRepository.saveAndFlush(child);
        }

        var subIssues = issueDetail
                .inspect(workspace.getId(), accountId(student), parent.getId())
                .path("issue")
                .path("subIssues");

        assertThat(subIssues.path("total").asInt()).isEqualTo(total);
        assertThat(subIssues.has("completed")).isEqualTo(known);
        if (known) assertThat(subIssues.path("completed").asInt()).isEqualTo(1);
    }

    @Test
    void shouldNameNoRelatedWorkOrClosingPullRequestOutsideTheScopeTheIssueWasReadIn() {
        Issue assigned = issue(course, 61, tutor, "Ship the guide.");
        Issue hiddenParent = issue(hidden, 62, tutor, "HIDDEN-PARENT");
        assigned.setParentIssue(hiddenParent);
        assigned.addAssignee(student);
        Issue hiddenBlocker = issue(hidden, 63, tutor, "HIDDEN-BLOCKER");
        assigned.getBlockedBy().add(hiddenBlocker);
        assigned = issueRepository.save(assigned);
        // Monitored only by another workspace on the same instance.
        Workspace other = createWorkspace("other-context", "Other", "other-context", AccountType.ORG, tutor);
        WorkspaceTestFixtures.connectGitLab(connectionRepository, other, INSTANCE);
        Repository foreign = repository(instance, "context/foreign");
        monitor(other, foreign);
        listed(foreign, student);
        Issue foreignSub = issue(foreign, 64, tutor, "FOREIGN-SUB");
        foreignSub.setParentIssue(assigned);
        issueRepository.save(foreignSub);
        Issue visibleSub = issue(course, 65, tutor, "Visible sub-issue.");
        visibleSub.setParentIssue(assigned);
        issueRepository.save(visibleSub);
        Issue visibleBlocked = issue(course, 66, tutor, "Visible blocked issue.");
        visibleBlocked.getBlockedBy().add(assigned);
        issueRepository.save(visibleBlocked);
        for (Repository repository : List.of(hidden, foreign, course)) {
            PullRequest closing = pullRequest(repository, 70 + (int) (repository.getId() % 20), tutor);
            closing.getClosingIssues().add(assigned);
            pullRequestRepository.save(closing);
        }

        JsonNode issue = issueDetail
                .inspect(workspace.getId(), accountId(student), assigned.getId())
                .path("issue");

        assertThat(issue.has("parentIssue")).isFalse();
        assertThat(issue.path("blockedBy")).isEmpty();
        assertThat(issue.path("subIssues")
                        .path("items")
                        .valueStream()
                        .map(item -> item.path("number").asInt()))
                .containsExactly(65);
        assertThat(issue.path("blocking")
                        .valueStream()
                        .map(item -> item.path("number").asInt()))
                .containsExactly(66);
        assertThat(issue.path("subIssues").path("items").get(0).path("url").asString())
                .as("a related item carries its whole link")
                .isEqualTo(INSTANCE + "/context/course/-/issues/65");
        assertThat(issue.path("closingPullRequests")
                        .valueStream()
                        .map(pr -> pr.path("url").asString()))
                .singleElement()
                .asString()
                .contains("context/course");
        assertThat(issue.toString()).doesNotContain("context/hidden", "context/foreign");
    }

    /**
     * The developer's work under the path this workspace monitors, on the instance it no longer connects to: their
     * account also holds an identity there.
     */
    private long workOnAPreviousInstance() {
        IdentityProvider previous = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://gitlab.previous.example")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.previous.example")));
        User former = userRepository.save(TestUserFactory.createUser(nativeIds.incrementAndGet(), "former", previous));
        User colleague =
                userRepository.save(TestUserFactory.createUser(nativeIds.incrementAndGet(), "colleague", previous));
        Repository samePath = repository(previous, "context/course");
        listed(samePath, former);
        PullRequest own = pullRequest(samePath, 81, former);
        review(own, colleague, "PREVIOUS-INSTANCE-REVIEW-RECEIVED");
        review(pullRequest(samePath, 82, colleague), former, "PREVIOUS-INSTANCE-REVIEW");
        issue(samePath, 83, former, "PREVIOUS-INSTANCE-ISSUE");
        Issue assigned = issue(samePath, 84, colleague, "PREVIOUS-INSTANCE-ASSIGNED");
        assigned.addAssignee(former);
        issueRepository.save(assigned);
        PullRequest asking = pullRequest(samePath, 85, colleague);
        Map<User, RequestedReviewer.@Nullable ReviewState> reviewers = new HashMap<>();
        reviewers.put(former, RequestedReviewer.ReviewState.UNREVIEWED);
        asking.replaceRequestedReviewers(reviewers, yesterday);
        pullRequestRepository.save(asking);
        commit(samePath, former, "PREVIOUS-INSTANCE-COMMIT", yesterday, null);
        long account = accountId(student);
        Identity previousIdentity = new Identity();
        previousIdentity.setAccount(accountRepository.findById(account).orElseThrow());
        previousIdentity.setProviderId(Objects.requireNonNull(previous.getId()));
        previousIdentity.setProviderUserKey(former.getNativeId().toString());
        identityRepository.saveAndFlush(previousIdentity);
        return account;
    }

    @Test
    void shouldReadNoActivityFromTheSameRepositoryPathOnAnotherInstance() {
        long developer = workOnAPreviousInstance();

        JsonNode payload = activity.buildPayload(workspace.getId(), developer);

        for (String list : List.of("pullRequests", "issues", "reviewsGiven", "comments", "inlineComments", "commits")) {
            assertThat(payload.path(list)).as(list).isEmpty();
        }
    }

    @Test
    void shouldListNoRecentWorkFromTheSameRepositoryPathOnAnotherInstance() {
        long developer = workOnAPreviousInstance();

        JsonNode payload = recentAuthoredWork.buildPayload(workspace.getId(), developer);

        assertThat(payload.path("pullRequests")).isEmpty();
        assertThat(payload.path("issues")).isEmpty();
    }

    @Test
    void shouldListNoAssignedIssueOrOwedReviewFromTheSameRepositoryPathOnAnotherInstance() {
        long developer = workOnAPreviousInstance();

        JsonNode payload = workspaceContext.buildPayload(workspace.getId(), developer);

        assertThat(payload.path("assignedIssues")).isEmpty();
        assertThat(payload.path("pendingReviewRequests")).isEmpty();
    }

    @Test
    void shouldCountNothingFromTheSameRepositoryPathOnAnotherInstance() {
        long developer = workOnAPreviousInstance();

        JsonNode payload = userContext.buildPayload(workspace.getId(), developer);

        assertThat(payload.path("openWork").valueStream().map(JsonNode::asLong)).containsOnly(0L);
        for (String period : List.of("recentPeriod", "previousPeriod")) {
            assertThat(payload.path(period)
                            .valueStream()
                            .filter(JsonNode::isNumber)
                            .map(JsonNode::asLong))
                    .containsOnly(0L);
        }
    }

    @Test
    void shouldCountTwoPullRequestsFromOneAuthorAndGiveTheAgeOfTheOlderPullRequest() {
        Instant today = Instant.now();
        Instant monthAgo = today.truncatedTo(ChronoUnit.SECONDS).minus(Duration.ofDays(30));
        for (int number : List.of(86, 87)) {
            askForReview(number, number == 86 ? monthAgo : monthAgo.plus(Duration.ofDays(1)), today);
        }

        JsonNode counts = read(userContext, UserContentSource.OUTPUT_KEY);
        JsonNode lists = read(workspaceContext, WorkspaceContentSource.OUTPUT_KEY);
        assertAll(
                () -> {
                    assertThat(lists.path("pendingReviewRequests")).hasSize(2);
                    JsonNode older = lists.path("pendingReviewRequests").get(1);
                    assertThat(older.path("prCreatedAt").asString()).isEqualTo(monthAgo.toString());
                    assertThat(older.path("prOpenDays").asInt()).isEqualTo(30);
                    assertThat(lists.toString()).doesNotContain("waiting", "focusSuggestions");
                },
                () -> {
                    assertThat(counts.at("/openWork/openPullRequestsAwaitingYourReview")
                                    .asInt())
                            .isEqualTo(2);
                    assertThat(counts.toString()).doesNotContain("teammates", "insights");
                });
    }

    @Test
    void shouldReadTheOtherListAfterPostgresAbortsAListQuery() {
        askForReview(88, yesterday, Instant.now());
        var work = mock(ConversationWorkQuery.class, delegatesTo(workQuery));
        var transactions = context.getBean(TransactionTemplate.class);
        doAnswer(call -> transactions.execute(status -> {
                    jdbc.queryForObject("SELECT 1 / 0", Integer.class);
                    return List.of();
                }))
                .when(work)
                .findAssignedOpenIssues(workspace.getId(), accountId(student));
        var proxy = new ProxyFactory(
                new WorkspaceContentSource(accounts, context.getBean(Workspaces.class), work, objectMapper));
        proxy.addAdvisor(context.getBean(BeanFactoryTransactionAttributeSourceAdvisor.class));

        JsonNode lists = read((ContentSource) proxy.getProxy(), WorkspaceContentSource.OUTPUT_KEY);

        assertThat(lists.at("/unavailableLists/assignedIssues").asString()).isEqualTo("UNAVAILABLE");
        assertThat(lists.has("assignedIssues")).isFalse();
        assertThat(lists.has("assignedIssuesTruncated")).isFalse();
        assertThat(lists.path("pendingReviewRequests")
                        .valueStream()
                        .map(review -> review.path("prNumber").asInt()))
                .containsExactly(88);
    }

    @Test
    void shouldCountMergesOnEitherSideOfTheRollingBoundaryInANonUtcZone() {
        var localNow = ZonedDateTime.of(2026, 3, 31, 1, 0, 0, 0, ZoneId.of("Europe/Berlin"));
        Instant end = localNow.toInstant();
        Instant boundary = end.minus(Duration.ofDays(7));
        for (int secondsFromBoundary : List.of(-1, 0, 1)) {
            PullRequest pr = pullRequest(course, 110 + secondsFromBoundary, student);
            pr.setCreatedAt(end.minus(Duration.ofDays(10)));
            pr.setState(PullRequest.State.CLOSED);
            pr.setMergedAt(boundary.plusSeconds(secondsFromBoundary));
            pullRequestRepository.save(pr);
        }

        var source = new UserContentSource(accounts, workQuery, objectMapper, Clock.fixed(end, localNow.getZone()));
        JsonNode counts = read(source, UserContentSource.OUTPUT_KEY);

        JsonNode recent = counts.path("recentPeriod");
        assertThat(recent.path("periodStartAt").asString()).isEqualTo("2026-03-23T23:00:00Z");
        assertThat(recent.path("periodEndAt").asString()).isEqualTo("2026-03-30T23:00:00Z");
        assertThat(recent.path("mergedAuthoredPullRequests").asInt()).isEqualTo(1);
        JsonNode previous = counts.path("previousPeriod");
        assertThat(previous.path("periodStartAt").asString()).isEqualTo("2026-03-16T23:00:00Z");
        assertThat(previous.path("periodEndAt").asString()).isEqualTo("2026-03-23T23:00:00Z");
        assertThat(previous.path("mergedAuthoredPullRequests").asInt()).isEqualTo(2);
    }

    @Test
    void shouldDateTheDevelopersOwnReviewsCommentsAndCommitsAndLeaveOutHiddenRepositories() {
        PullRequest theirs = pullRequest(course, 21, tutor);
        review(theirs, student, "Please add a test for the empty input.");
        review(theirs, tutor, "Not the developer's review.");
        PullRequest hiddenWork = pullRequest(hidden, 22, tutor);
        review(hiddenWork, student, "Hidden review.");
        comment(issue(course, 23, tutor, "A question."), student, "I can take this one.");
        commit(course, student, "Add the empty-input test", yesterday, null);
        commit(hidden, student, "Hidden commit", yesterday, null);

        JsonNode payload = read(activity, ActivityContentSource.OUTPUT_KEY);

        assertThat(payload.path("reviewsGiven")).hasSize(1);
        JsonNode given = payload.path("reviewsGiven").get(0);
        assertThat(given.path("pullRequest").path("number").asInt()).isEqualTo(21);
        assertThat(given.path("pullRequest").path("author").asString()).isEqualTo("coach");
        assertThat(given.path("submittedAt").asString()).isEqualTo(yesterday.toString());
        assertThat(given.path("words").asString()).isEqualTo("Please add a test for the empty input.");
        assertThat(given.path("url").asString()).isEqualTo(INSTANCE + "/context/course/-/merge_requests/21#review");
        assertThat(payload.path("comments")
                        .valueStream()
                        .map(c -> c.path("words").asString()))
                .containsExactly("I can take this one.");
        assertThat(payload.path("commits")
                        .valueStream()
                        .map(c -> c.path("headline").asString()))
                .containsExactly("Add the empty-input test");
        assertThat(payload.toString()).doesNotContain("Hidden");
    }

    @Test
    void shouldListAuthoredWorkWithItsDatesAndLeaveOutAHiddenRepository() {
        pullRequest(course, 31, student);
        pullRequest(hidden, 32, student);

        JsonNode payload = read(recentAuthoredWork, RecentAuthoredWorkContentSource.OUTPUT_KEY);

        assertThat(payload.path("pullRequests")
                        .valueStream()
                        .map(pr -> pr.path("number").asInt()))
                .containsExactly(31);
        JsonNode listed = payload.path("pullRequests").get(0);
        assertThat(listed.path("repository").asString()).isEqualTo("context/course");
        assertThat(listed.path("createdAt").asString()).isEqualTo(yesterday.toString());
    }

    @Test
    void shouldLeaveAPullRequestInAHiddenRepositoryOutOfTheListAndItsDetail() {
        pullRequest(course, 41, student);
        PullRequest inHiddenRepository = pullRequest(hidden, 42, student);

        JsonNode payload = read(mergeReadiness, MergeReadinessContentSource.OUTPUT_KEY);
        JsonNode detail = mergeReadiness
                .read(
                        workspace.getId(),
                        accountId(student),
                        MergeReadinessContentSource.resourceOf(inHiddenRepository.getId()),
                        ConversationContextRequest.Sources.NONE)
                .orElseThrow();

        assertThat(payload.path("pullRequests")
                        .valueStream()
                        .map(pr -> pr.path("number").asInt()))
                .containsExactly(41);
        assertThat(payload.path("pullRequests").get(0).path("url").asString())
                .isEqualTo(INSTANCE + "/context/course/-/merge_requests/41");
        assertThat(detail.path("status").asString()).isEqualTo("NOT_FOUND");
    }

    /**
     * #5277: an issue's document names related work of other repositories, so it reports the repository of every item
     * whose words it holds. A document that names no item the developer can read reports nothing.
     */
    @Test
    void shouldReportTheRepositoryOfEveryItemThatAnIssueDocumentNames() {
        Repository planning = monitored("context/planning");
        Issue parent = issue(planning, 61, tutor, "Plan the course.");
        Issue authored = issue(course, 62, student, "Write the parser.");
        authored.setParentIssue(parent);
        authored = issueRepository.save(authored);
        Issue unreadable = issue(course, 63, tutor, "Someone else's task.");
        Set<Long> heard = new TreeSet<>();
        Set<Long> items = new TreeSet<>();
        var sources = new ConversationContextRequest.Sources() {
            @Override
            public void scmItem(long itemId, String file) {
                items.add(itemId);
            }

            @Override
            public void repository(long repositoryId, String file) {
                heard.add(repositoryId);
            }
        };

        JsonNode found = issueDetail
                .read(workspace.getId(), accountId(student), IssueDetailSource.resourceOf(authored.getId()), sources)
                .orElseThrow();

        assertThat(found.path("issue").path("parentIssue").path("number").asInt())
                .isEqualTo(61);
        assertThat(heard).containsExactlyInAnyOrder(course.getId(), planning.getId());
        assertThat(items).containsExactlyInAnyOrder(authored.getId(), parent.getId());

        heard.clear();
        items.clear();
        issueDetail.read(
                workspace.getId(), accountId(student), IssueDetailSource.resourceOf(unreadable.getId()), sources);
        assertThat(heard).isEmpty();
        assertThat(items).isEmpty();
    }

    /** #5277: a pull request's merge readiness document reports the pull request's repository. */
    @Test
    void shouldReportThePullRequestsRepositoryForItsMergeReadiness() {
        PullRequest authored = pullRequest(course, 64, student);
        Set<Long> heard = new TreeSet<>();
        Set<Long> items = new TreeSet<>();
        var sources = new ConversationContextRequest.Sources() {
            @Override
            public void scmItem(long itemId, String file) {
                items.add(itemId);
            }

            @Override
            public void repository(long repositoryId, String file) {
                heard.add(repositoryId);
            }
        };

        assertThat(mergeReadiness.read(
                        workspace.getId(),
                        accountId(student),
                        MergeReadinessContentSource.resourceOf(authored.getId()),
                        sources))
                .isPresent();

        assertThat(heard).containsExactly(course.getId());
        assertThat(items).containsExactly(authored.getId());
    }

    @Test
    void shouldAnswerOnlyItsOwnItemPaths() {
        Issue authored = issue(course, 51, student, "My own task.");

        assertThat(issueDetail.read(
                        workspace.getId(),
                        accountId(student),
                        ConversationContextPaths.issue(authored.getId()),
                        ConversationContextRequest.Sources.NONE))
                .get()
                .extracting(found ->
                        found.path("issue").path("developerRelation").get(0).asString())
                .isEqualTo("AUTHOR");
        assertThat(issueDetail.read(
                        workspace.getId(),
                        accountId(student),
                        ConversationContextPaths.mergeReadiness(authored.getId()),
                        ConversationContextRequest.Sources.NONE))
                .isEmpty();
        assertThat(mergeReadiness.read(
                        workspace.getId(),
                        accountId(student),
                        ConversationContextPaths.issue(authored.getId()),
                        ConversationContextRequest.Sources.NONE))
                .isEmpty();
        assertThat(issueDetail.supports(new ConversationContextRequest(
                        workspace.getId(),
                        accountId(student),
                        UUID.randomUUID(),
                        null,
                        Access.FULL,
                        ConversationContextRequest.Sources.NONE)))
                .as("the issue detail is read on demand only")
                .isFalse();
    }

    @Test
    void shouldListAssignedIssuesWithTheirResourceDatesAndLabelsAndLeaveOutAHiddenRepository() {
        Issue assigned = issue(course, 91, tutor, "Write the guide.");
        assigned.addAssignee(student);
        assigned = issueRepository.save(assigned);
        Issue inHiddenRepository = issue(hidden, 92, tutor, "Hidden task.");
        inHiddenRepository.addAssignee(student);
        issueRepository.save(inHiddenRepository);

        JsonNode payload = workspaceContext.buildPayload(workspace.getId(), accountId(student));

        assertThat(payload.path("assignedIssues")
                        .valueStream()
                        .map(issue -> issue.path("number").asInt()))
                .containsExactly(91);
        JsonNode listed = payload.path("assignedIssues").get(0);
        assertThat(listed.path("resource").asString()).isEqualTo(ConversationContextPaths.issue(assigned.getId()));
        assertThat(listed.path("repository").asString()).isEqualTo("context/course");
        assertThat(listed.path("createdAt").asString()).isEqualTo(yesterday.toString());
        assertThat(listed.path("labels").isArray()).isTrue();
    }

    @Test
    void shouldSayActivityAndAuthoredWorkAreUnavailableWithoutAConnectedInstance() {
        Workspace unconnected =
                createWorkspace("no-instance-context", "No instance", "no-instance", AccountType.ORG, student);

        JsonNode activityPayload = activity.buildPayload(unconnected.getId(), accountId(student));
        JsonNode authoredPayload = recentAuthoredWork.buildPayload(unconnected.getId(), accountId(student));

        assertThat(activityPayload.path("status").asString()).isEqualTo("UNAVAILABLE");
        assertThat(authoredPayload.path("status").asString()).isEqualTo("UNAVAILABLE");
        assertThat(authoredPayload.path("pullRequests")).isEmpty();
    }

    @Test
    void shouldSayEveryListIsUnknownNotEmptyForAnAccountWithoutALinkedIdentity() {
        long unlinked = Objects.requireNonNull(accountRepository
                .saveAndFlush(new Account("No linked identity"))
                .getId());

        List<JsonNode> payloads = List.of(
                userContext.buildPayload(workspace.getId(), unlinked),
                workspaceContext.buildPayload(workspace.getId(), unlinked),
                activity.buildPayload(workspace.getId(), unlinked),
                recentAuthoredWork.buildPayload(workspace.getId(), unlinked),
                mergeReadiness.buildPayload(workspace.getId(), unlinked));

        assertThat(payloads).allSatisfy(payload -> {
            assertThat(payload.path("status").asString()).isEqualTo("UNAVAILABLE");
            assertThat(payload.path("reason").asString()).contains("no linked identity");
        });
        assertThat(payloads.getFirst().has("recentPeriod"))
                .as("unknown counts are absent, never zero")
                .isFalse();
    }

    private JsonNode inspect(PullRequest pr) {
        return mergeReadiness
                .inspect(workspace.getId(), accountId(student), pr.getId())
                .path("pullRequests")
                .get(0);
    }

    private JsonNode read(ContentSource source, String key) {
        Map<String, byte[]> files = new HashMap<>();
        source.contribute(
                new ConversationContextRequest(
                        workspace.getId(),
                        accountId(student),
                        UUID.randomUUID(),
                        null,
                        Access.FULL,
                        ConversationContextRequest.Sources.NONE),
                files);
        return objectMapper.readTree(Objects.requireNonNull(files.get(key)));
    }

    private Repository monitored(String path) {
        Repository repository = repository(instance, path);
        monitor(workspace, repository);
        listed(repository, student);
        return repository;
    }

    /** The repository's last complete listing names {@code reader}, so only the other scope rules decide here. */
    private void listed(Repository repository, User reader) {
        WorkspaceTestFixtures.enabledGitLabFeatures(jdbc, repository.getId());
        WorkspaceTestFixtures.completeListing(
                jdbc,
                repository.getId(),
                Duration.ZERO,
                Map.of(reader.getId(), RepositoryCollaborator.Permission.WRITE));
    }

    private void monitor(Workspace target, Repository repository) {
        RepositoryToMonitor monitor = new RepositoryToMonitor();
        monitor.setWorkspaceId(target.getId());
        WorkspaceTestFixtures.bindMonitor(monitor, WorkspaceTestFixtures.sourceId(target.getId()));
        monitor.setNameWithOwner(repository.getNameWithOwner());
        monitor.setNativeId(repository.getNativeId());
        monitorRepository.save(monitor);
    }

    private Repository repository(IdentityProvider provider, String path) {
        Repository repository = new Repository();
        repository.setNativeId(nativeIds.incrementAndGet());
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setName(path.substring(path.indexOf('/') + 1));
        repository.setNameWithOwner(path);
        repository.setHtmlUrl(provider.getServerUrl() + "/" + path);
        repository.setVisibility(Repository.Visibility.PRIVATE);
        repository.setDefaultBranch("main");
        repository.setCreatedAt(yesterday);
        repository.setUpdatedAt(yesterday);
        repository.setPushedAt(yesterday);
        return repositoryRepository.save(repository);
    }

    /** A team setting hiding the repository from contributions, which every developer surface leaves out. */
    private void hide(Repository repository) {
        Team team = new Team();
        team.setNativeId(nativeIds.incrementAndGet());
        team.setProviderId(Objects.requireNonNull(instance.getId()));
        team.setOrganizationMissingSince(Instant.now());
        team.setName("Hidden work");
        team.setSlug("hidden-work-" + team.getNativeId());
        team.setHtmlUrl(INSTANCE + "/groups/context/hidden-work");
        team.setPrivacy(Team.Privacy.VISIBLE);
        WorkspaceTeamRepositorySettings settings =
                new WorkspaceTeamRepositorySettings(workspace.getId(), teamRepository.save(team), repository);
        settings.setHiddenFromContributions(true);
        teamRepositorySettings.save(settings);
    }

    private void askForReview(int number, Instant createdAt, Instant observedAt) {
        PullRequest pr = pullRequest(course, number, tutor);
        pr.setCreatedAt(createdAt);
        Map<User, RequestedReviewer.@Nullable ReviewState> reviewers = new HashMap<>();
        reviewers.put(student, RequestedReviewer.ReviewState.UNREVIEWED);
        pr.replaceRequestedReviewers(reviewers, observedAt);
        pullRequestRepository.save(pr);
    }

    private PullRequest pullRequest(Repository repository, int number, User author) {
        PullRequest pr = new PullRequest();
        pr.setNativeId(nativeIds.incrementAndGet());
        pr.setProviderId(repository.getProviderId());
        pr.setRepository(repository);
        pr.setNumber(number);
        pr.setTitle("MR !" + number);
        pr.setState(PullRequest.State.OPEN);
        pr.setHtmlUrl(repository.getHtmlUrl() + "/-/merge_requests/" + number);
        pr.setAuthor(author);
        pr.setHeadRefName("feature-" + number);
        pr.setBaseRefName("main");
        pr.setCreatedAt(yesterday);
        pr.setUpdatedAt(yesterday);
        return pullRequestRepository.save(pr);
    }

    private Issue issue(Repository repository, int number, User author, String body) {
        Issue issue = new Issue();
        issue.setNativeId(nativeIds.incrementAndGet());
        issue.setProviderId(repository.getProviderId());
        issue.setRepository(repository);
        issue.setNumber(number);
        issue.setTitle("Issue " + number);
        issue.setBody(body);
        issue.setState(Issue.State.OPEN);
        issue.setHtmlUrl(repository.getHtmlUrl() + "/-/issues/" + number);
        issue.setAuthor(author);
        issue.setCreatedAt(yesterday);
        issue.setUpdatedAt(yesterday);
        return issueRepository.save(issue);
    }

    private void comment(Issue issue, User author, String body) {
        IssueComment comment = new IssueComment();
        comment.setNativeId(nativeIds.incrementAndGet());
        comment.setProviderId(issue.getProviderId());
        comment.setIssue(issue);
        comment.setAuthor(author);
        comment.setBody(body);
        comment.setHtmlUrl(issue.getHtmlUrl() + "#note_" + comment.getNativeId());
        comment.setAuthorAssociation(AuthorAssociation.MEMBER);
        comment.setCreatedAt(yesterday);
        commentRepository.save(comment);
    }

    private void review(PullRequest pr, User reviewer, String body) {
        PullRequestReview review = new PullRequestReview();
        review.setNativeId(nativeIds.incrementAndGet());
        review.setProviderId(pr.getProviderId());
        review.setPullRequest(pr);
        review.setAuthor(reviewer);
        review.setState(PullRequestReview.State.COMMENTED);
        review.setBody(body);
        review.setHtmlUrl(pr.getHtmlUrl() + "#review");
        review.setSubmittedAt(yesterday);
        reviewRepository.save(review);
    }

    private Commit commit(Repository repository, User author, String message, Instant at, @Nullable PullRequest of) {
        Commit commit = new Commit();
        commit.setSha(String.format(Locale.ROOT, "%040x", nativeIds.incrementAndGet()));
        commit.setMessage(message);
        commit.setHtmlUrl(repository.getHtmlUrl() + "/-/commit/" + commit.getSha());
        commit.setAuthoredAt(at);
        commit.setCommittedAt(at);
        commit.setRepository(repository);
        commit.setAuthor(author);
        if (of != null) {
            commit.getAssociatedPullRequests().add(of);
        }
        return commitRepository.save(commit);
    }

    private static CommitFileChange fileChange(Commit commit, String path, int additions, int deletions) {
        CommitFileChange change = new CommitFileChange();
        change.setCommit(commit);
        change.setFilename(path);
        change.setChangeType(CommitFileChange.ChangeType.MODIFIED);
        change.setAdditions(additions);
        change.setDeletions(deletions);
        change.setChanges(additions + deletions);
        return change;
    }
}
