package de.tum.cit.aet.hephaestus.work.scm.context;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Place;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Work;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ContentSource;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextPaths;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest.Access;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHRepositoryPermission;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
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
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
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
    private MergeReadinessContentSource mergeReadiness;

    @Autowired
    private IssueDetailSource issueDetail;

    @Autowired
    private ActivityContentSource activity;

    @Autowired
    private RecentAuthoredWorkContentSource recentAuthoredWork;

    @Autowired
    private IdentityRepository identityRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private ConnectionRepository connectionRepository;

    private final AtomicLong nativeIds = new AtomicLong(140_000);
    private final Instant yesterday = Instant.now().minus(Duration.ofDays(1)).truncatedTo(ChronoUnit.SECONDS);

    private IdentityProvider instance;
    private Workspace workspace;
    private Place course;
    private Place unmonitored;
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
        unmonitored = repository(instance, "context/unmonitored");
        listed(unmonitored, student);
    }

    @Test
    void shouldGiveThePullRequestsReviewersCommitsAndFileTotalsAndSayWhenFilesWereNotCaptured() {
        Work pr = pullRequest(course, 3, student);
        User mentor = userRepository.save(TestUserFactory.createUser(nativeIds.incrementAndGet(), "mentor", instance));
        reviewer(pr, tutor, "UNREVIEWED");
        reviewer(pr, mentor, "APPROVED");
        change(pr, Map.of("commits", 2));
        long first = commit(course, student, "Add the parser", yesterday.minusSeconds(60), pr);
        capture(first, Map.of("src/Parser.java", List.of(40, 2), "README.md", List.of(3, 0)));
        commit(course, student, "Fix the parser test", yesterday, pr);
        Work bare = pullRequest(course, 4, student);
        change(bare, Map.of("commits", 1));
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
                .isEqualTo(
                        fixtureRows.queryForObject("SELECT html_url FROM git_commit WHERE id = ?", String.class, first))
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
        Work pr = pullRequest(course, 5, student);
        long commit = commit(course, student, "Add the parser", yesterday, pr);
        capture(commit, Map.of("src/Parser.java", List.of(40, 2)));

        JsonNode unknown = inspect(pr);
        change(pr, Map.of("commits", 1, "changed_files", 1));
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
        // A row without a head was only named by another item.
        Work commentedOnly = pullRequest(course, 6, student);
        var named = new HashMap<String, @Nullable Object>();
        named.put("state", "closed");
        named.put("head_sha", null);
        change(commentedOnly, named);
        Work merged = pullRequest(course, 7, student);
        change(merged, Map.of("state", "merged", "merged_at", Timestamp.from(yesterday)));

        assertThat(inspect(commentedOnly).has("isMerged")).isFalse();
        assertThat(inspect(merged).path("isMerged").asBoolean()).isTrue();
    }

    @Test
    void shouldGiveAnAssignedIssueWithItsDiscussionAndNoIssueTheDeveloperDoesNotOwnOrCannotSee() {
        Work assigned = issue(course, 11, tutor, "Write the setup guide.");
        assign(assigned, student);
        comment(assigned, tutor, "Start with the install steps.");
        Work others = issue(course, 12, tutor, "Someone else's task.");
        Work inUnmonitoredRepository = issue(unmonitored, 13, student, "Unmonitored work.");

        JsonNode found = issueDetail
                .read(
                        workspace.getId(),
                        accountId(student),
                        IssueDetailSource.resourceOf(assigned.id()),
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
        assertThat(issue.path("comments").get(0).path("url").asString()).startsWith(assigned.url() + "#message-");
        for (Work unreadable : List.of(others, inUnmonitoredRepository)) {
            assertThat(issueDetail
                            .inspect(workspace.getId(), accountId(student), unreadable.id())
                            .path("status")
                            .asString())
                    .as("issue #%d", unreadable.number())
                    .isEqualTo("NOT_FOUND");
        }
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"INTERNAL", "REFUSED"})
    void shouldKeepLinkedIssueCommentsPartialWithoutProofOfStorage(@Nullable String unstored) {
        var work = issue(course, 14, student, "Work");
        var discussion = new HashMap<String, @Nullable Object>();
        discussion.put("user_notes_count", 0);
        discussion.put("discussions_unstored_notes", unstored);
        change(work, discussion);
        var detail = issueDetail
                .inspect(workspace.getId(), accountId(student), work.id())
                .path("issue");
        assertThat(detail.path("commentsStatus").asString()).isEqualTo("PARTIAL");
    }

    @Test
    void shouldDistinguishKnownEmptyIssueCommentsFromAStoredCountGap() {
        var work = issue(course, 14, student, "Work");
        change(work, Map.of("user_notes_count", 0, "discussions_unstored_notes", "NONE"));
        var empty = issueDetail
                .inspect(workspace.getId(), accountId(student), work.id())
                .path("issue");
        assertThat(empty.path("commentsStatus").asString()).isEqualTo("COMPLETE");
        assertThat(empty.path("commentsTotal").asInt()).isZero();

        change(work, Map.of("user_notes_count", 1));
        var gap = issueDetail
                .inspect(workspace.getId(), accountId(student), work.id())
                .path("issue");
        assertThat(gap.path("commentsStatus").asString()).isEqualTo("PARTIAL");
        assertThat(gap.path("commentsTotal").asInt()).isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource({"2, true", "3, false"})
    void shouldCountClosedSubIssuesOnlyWhenEveryChildOfTheIssueIsStored(int total, boolean known) {
        var parent = issue(course, 14, student, "Work");
        change(parent, Map.of("child_items_total", total));
        for (int number : List.of(15, 16)) {
            var child = issue(course, number, student, "Part");
            change(child, Map.of("parent_issue_id", parent.id(), "state", number == 15 ? "closed" : "opened"));
        }

        var subIssues = issueDetail
                .inspect(workspace.getId(), accountId(student), parent.id())
                .path("issue")
                .path("subIssues");

        assertThat(subIssues.path("total").asInt()).isEqualTo(total);
        assertThat(subIssues.has("completed")).isEqualTo(known);
        if (known) assertThat(subIssues.path("completed").asInt()).isEqualTo(1);
    }

    @Test
    void shouldNameNoRelatedWorkOrClosingPullRequestOutsideTheScopeTheIssueWasReadIn() {
        Work assigned = issue(course, 61, tutor, "Ship the guide.");
        Work unmonitoredParent = issue(unmonitored, 62, tutor, "UNMONITORED-PARENT");
        change(assigned, Map.of("parent_issue_id", unmonitoredParent.id()));
        assign(assigned, student);
        Work unmonitoredBlocker = issue(unmonitored, 63, tutor, "UNMONITORED-BLOCKER");
        block(assigned, unmonitoredBlocker);
        // Monitored only by another workspace on the same instance.
        Workspace other = createWorkspace("other-context", "Other", "other-context", AccountType.ORG, tutor);
        WorkspaceTestFixtures.connectGitLab(connectionRepository, other, INSTANCE);
        Place foreign = repository(instance, "context/foreign");
        monitor(other, foreign);
        listed(foreign, student);
        Work foreignSub = issue(foreign, 64, tutor, "FOREIGN-SUB");
        change(foreignSub, Map.of("parent_issue_id", assigned.id()));
        Work visibleSub = issue(course, 65, tutor, "Visible sub-issue.");
        change(visibleSub, Map.of("parent_issue_id", assigned.id()));
        Work visibleBlocked = issue(course, 66, tutor, "Visible blocked issue.");
        block(visibleBlocked, assigned);
        for (Place repository : List.of(unmonitored, foreign, course)) {
            Work closing = pullRequest(repository, 70 + (int) (repository.id() % 20), tutor);
            fixtureRows.update(
                    "INSERT INTO gitlab.merge_request_closing_issue (merge_request_id, issue_id) VALUES (?, ?)",
                    closing.id(),
                    assigned.id());
        }

        JsonNode issue = issueDetail
                .inspect(workspace.getId(), accountId(student), assigned.id())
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
        assertThat(issue.toString()).doesNotContain("context/unmonitored", "context/foreign");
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
        Place samePath = repository(previous, "context/course");
        listed(samePath, former);
        Work own = pullRequest(samePath, 81, former);
        review(own, colleague, "PREVIOUS-INSTANCE-REVIEW-RECEIVED");
        review(pullRequest(samePath, 82, colleague), former, "PREVIOUS-INSTANCE-REVIEW");
        issue(samePath, 83, former, "PREVIOUS-INSTANCE-ISSUE");
        Work assigned = issue(samePath, 84, colleague, "PREVIOUS-INSTANCE-ASSIGNED");
        assign(assigned, former);
        Work asking = pullRequest(samePath, 85, colleague);
        reviewer(asking, former, "UNREVIEWED");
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
    void shouldDateTheDevelopersOwnReviewsCommentsAndCommitsAndLeaveOutUnmonitoredRepositories() {
        Work theirs = pullRequest(course, 21, tutor);
        review(theirs, student, "Please add a test for the empty input.");
        review(theirs, tutor, "Not the developer's review.");
        Work unmonitoredWork = pullRequest(unmonitored, 22, tutor);
        review(unmonitoredWork, student, "Unmonitored review.");
        comment(issue(course, 23, tutor, "A question."), student, "I can take this one.");
        commit(course, student, "Add the empty-input test", yesterday, null);
        commit(unmonitored, student, "Unmonitored commit", yesterday, null);

        JsonNode payload = read(activity, ActivityContentSource.OUTPUT_KEY);

        assertThat(payload.path("reviewsGiven")).hasSize(1);
        JsonNode given = payload.path("reviewsGiven").get(0);
        assertThat(given.path("pullRequest").path("number").asInt()).isEqualTo(21);
        assertThat(given.path("pullRequest").path("author").asString()).isEqualTo("coach");
        assertThat(given.path("submittedAt").asString()).isEqualTo(yesterday.toString());
        assertThat(given.path("url").asString()).isEqualTo(INSTANCE + "/context/course/-/merge_requests/21#review");
        assertThat(payload.path("inlineComments")
                        .valueStream()
                        .map(c -> c.path("words").asString()))
                .containsExactly("Please add a test for the empty input.");
        assertThat(payload.path("comments")
                        .valueStream()
                        .map(c -> c.path("words").asString()))
                .containsExactly("I can take this one.");
        assertThat(payload.path("commits")
                        .valueStream()
                        .map(c -> c.path("headline").asString()))
                .containsExactly("Add the empty-input test");
        assertThat(payload.toString()).doesNotContain("Unmonitored");
    }

    @Test
    void shouldListAuthoredWorkWithItsDatesAndLeaveOutAnUnmonitoredRepository() {
        pullRequest(course, 31, student);
        pullRequest(unmonitored, 32, student);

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
    void shouldLeaveAPullRequestInAnUnmonitoredRepositoryOutOfTheListAndItsDetail() {
        pullRequest(course, 41, student);
        Work inUnmonitoredRepository = pullRequest(unmonitored, 42, student);

        JsonNode payload = read(mergeReadiness, MergeReadinessContentSource.OUTPUT_KEY);
        JsonNode detail = mergeReadiness
                .read(
                        workspace.getId(),
                        accountId(student),
                        MergeReadinessContentSource.resourceOf(inUnmonitoredRepository.id()),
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
        Place planning = monitored("context/planning");
        Work parent = issue(planning, 61, tutor, "Plan the course.");
        Work authored = issue(course, 62, student, "Write the parser.");
        change(authored, Map.of("parent_issue_id", parent.id()));
        Work unreadable = issue(course, 63, tutor, "Someone else's task.");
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
                .read(workspace.getId(), accountId(student), IssueDetailSource.resourceOf(authored.id()), sources)
                .orElseThrow();

        assertThat(found.path("issue").path("parentIssue").path("number").asInt())
                .isEqualTo(61);
        assertThat(heard).containsExactlyInAnyOrder(course.id(), planning.id());
        assertThat(items).containsExactlyInAnyOrder(authored.id(), parent.id());

        heard.clear();
        items.clear();
        issueDetail.read(workspace.getId(), accountId(student), IssueDetailSource.resourceOf(unreadable.id()), sources);
        assertThat(heard).isEmpty();
        assertThat(items).isEmpty();
    }

    /** #5277: a pull request's merge readiness document reports the pull request's repository. */
    @Test
    void shouldReportThePullRequestsRepositoryForItsMergeReadiness() {
        Work authored = pullRequest(course, 64, student);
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
                        MergeReadinessContentSource.resourceOf(authored.id()),
                        sources))
                .isPresent();

        assertThat(heard).containsExactly(course.id());
        assertThat(items).containsExactly(authored.id());
    }

    @Test
    void shouldAnswerOnlyItsOwnItemPaths() {
        Work authored = issue(course, 51, student, "My own task.");

        assertThat(issueDetail.read(
                        workspace.getId(),
                        accountId(student),
                        ConversationContextPaths.issue(authored.id()),
                        ConversationContextRequest.Sources.NONE))
                .get()
                .extracting(found ->
                        found.path("issue").path("developerRelation").get(0).asString())
                .isEqualTo("AUTHOR");
        assertThat(issueDetail.read(
                        workspace.getId(),
                        accountId(student),
                        ConversationContextPaths.mergeReadiness(authored.id()),
                        ConversationContextRequest.Sources.NONE))
                .isEmpty();
        assertThat(mergeReadiness.read(
                        workspace.getId(),
                        accountId(student),
                        ConversationContextPaths.issue(authored.id()),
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
                activity.buildPayload(workspace.getId(), unlinked),
                recentAuthoredWork.buildPayload(workspace.getId(), unlinked),
                mergeReadiness.buildPayload(workspace.getId(), unlinked));

        assertThat(payloads).allSatisfy(payload -> {
            assertThat(payload.path("status").asString()).isEqualTo("UNAVAILABLE");
            assertThat(payload.path("reason").asString()).contains("no linked identity");
        });
    }

    private JsonNode inspect(Work pr) {
        return mergeReadiness
                .inspect(workspace.getId(), accountId(student), pr.id())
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

    private Place monitored(String path) {
        Place repository = repository(instance, path);
        monitor(workspace, repository);
        listed(repository, student);
        return repository;
    }

    /** The repository's last complete listing names {@code reader}, so only the other scope rules decide here. */
    private void listed(Place repository, User reader) {
        WorkspaceTestFixtures.enabledGitLabFeatures(jdbc, repository.id());
        WorkspaceTestFixtures.completeListing(
                jdbc, repository.id(), Duration.ZERO, Map.of(reader.getId(), GHRepositoryPermission.WRITE));
    }

    private void monitor(Workspace target, Place project) {
        StoredWorkFixtures.connect(jdbc, target.getId(), WorkspaceTestFixtures.sourceId(target.getId()), project);
    }

    private Place repository(IdentityProvider provider, String path) {
        return StoredWorkFixtures.place(jdbc, provider, path, nativeIds.incrementAndGet(), "PRIVATE");
    }

    /** A merge request whose numbers of commits and changed files GitLab did not say. */
    private Work pullRequest(Place project, int number, User author) {
        Work change = StoredWorkFixtures.work(jdbc, project, true, number, "MR !" + number, null);
        fixtureRows.update("""
                UPDATE gitlab.merge_request SET author_id = ?, created_at = ?, updated_at = ?, commits = NULL,
                    changed_files = NULL WHERE id = ?
                """, author.getId(), Timestamp.from(yesterday), Timestamp.from(yesterday), change.id());
        return change;
    }

    private Work issue(Place project, int number, User author, String body) {
        Work issue = StoredWorkFixtures.work(jdbc, project, false, number, "Issue " + number, body);
        change(
                issue,
                Map.of(
                        "author_id",
                        author.getId(),
                        "created_at",
                        Timestamp.from(yesterday),
                        "updated_at",
                        Timestamp.from(yesterday)));
        return issue;
    }

    private void change(Work work, Map<String, ? extends @Nullable Object> values) {
        StoredWorkFixtures.change(jdbc, work, values);
    }

    private void assign(Work issue, User user) {
        fixtureRows.update(
                "INSERT INTO gitlab.issue_assignee (issue_id, user_id) VALUES (?, ?)", issue.id(), user.getId());
    }

    private void block(Work blocked, Work blocking) {
        fixtureRows.update(
                "INSERT INTO gitlab.issue_blocking (blocked_issue_id, blocking_issue_id) VALUES (?, ?)",
                blocked.id(),
                blocking.id());
    }

    private void reviewer(Work change, User user, String state) {
        fixtureRows.update(
                "INSERT INTO gitlab.reviewer (merge_request_id, user_id, state) VALUES (?, ?, ?)",
                change.id(),
                user.getId(),
                state);
    }

    private void comment(Work issue, User author, String body) {
        StoredWorkFixtures.message(jdbc, issue, author.getId(), body, yesterday);
    }

    /** GitLab has no review of its own: the first note of a discussion on the code is one. */
    private void review(Work change, User reviewer, String body) {
        fixtureRows.update(
                """
                WITH started AS (
                    INSERT INTO gitlab.discussion (provider_id, native_id, merge_request_id, resolved, created_at)
                    VALUES (?, ?, ?, false, ?) RETURNING id, provider_id, merge_request_id, created_at)
                INSERT INTO gitlab.note (provider_id, native_id, merge_request_id, discussion_id, author_id, body, web_url,
                    new_path, new_line, created_at)
                SELECT provider_id, ?, merge_request_id, id, ?, ?, ?, 'src/Parser.java', 3, created_at FROM started
                """,
                change.place().providerId(),
                "discussion-" + nativeIds.incrementAndGet(),
                change.id(),
                Timestamp.from(yesterday),
                nativeIds.incrementAndGet(),
                reviewer.getId(),
                body,
                change.url() + "#review");
    }

    private long commit(Place project, User author, String message, Instant at, @Nullable Work of) {
        String sha = String.format(Locale.ROOT, "%040x", nativeIds.incrementAndGet());
        long commit = Objects.requireNonNull(fixtureRows.queryForObject(
                """
                INSERT INTO git_commit (sha, message, html_url, authored_at, committed_at, repository_id, author_id,
                    additions, deletions, changed_files)
                VALUES (?, ?, ?, ?, ?, ?, ?, 0, 0, 0) RETURNING id
                """,
                Long.class,
                sha,
                message,
                project.url() + "/-/commit/" + sha,
                Timestamp.from(at),
                Timestamp.from(at),
                project.id(),
                author.getId()));
        if (of != null) {
            fixtureRows.update(
                    "INSERT INTO gitlab.merge_request_commit (merge_request_id, commit_id) VALUES (?, ?)",
                    of.id(),
                    commit);
        }
        return commit;
    }

    /** @param files the added and the deleted lines of each file */
    private void capture(long commit, Map<String, List<Integer>> files) {
        fixtureRows.update(
                "UPDATE git_commit SET git_details_captured_at = ? WHERE id = ?", Timestamp.from(yesterday), commit);
        files.forEach((path, lines) ->
                fixtureRows.update("""
                INSERT INTO commit_file_change (commit_id, filename, change_type, additions, deletions, changes)
                VALUES (?, ?, 'MODIFIED', ?, ?, ?)
                """, commit, path, lines.get(0), lines.get(1), lines.get(0) + lines.get(1)));
    }
}
