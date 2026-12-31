package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.Discussion;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.DiscussionRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.Note;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.NoteRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.Approval;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.ApprovalRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.Reviewer;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.ReviewerRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ConnectedProjectFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.Project;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Source;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Reader;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** What GitLab's own tables say about a developer's merge request and its discussion. */
class GitLabOwnWorkIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final AtomicLong IDS = new AtomicLong(830_000);
    private static final Instant TEN = Instant.parse("2026-10-14T10:00:00Z");

    @Autowired
    private GitLabOwnWork own;

    @Autowired
    private ProjectRepository projects;

    @Autowired
    private ConnectedProjectRepository connected;

    @Autowired
    private MergeRequestRepository mergeRequests;

    @Autowired
    private GitLabIssueRepository issues;

    @Autowired
    private ApprovalRepository approvals;

    @Autowired
    private ReviewerRepository reviewers;

    @Autowired
    private DiscussionRepository discussions;

    @Autowired
    private NoteRepository notes;

    private IdentityProvider server = new IdentityProvider();
    private User author = new User();
    private User tutor = new User();
    private Project project = new Project();
    private long space;

    @BeforeEach
    void followOneProject() {
        server = ensureGitLabProvider();
        author = user("own-author");
        tutor = user("own-tutor");
        var workspace = createWorkspace("own-work", "Own work", "own-work", AccountType.ORG, author);
        connectActivitySource(workspace, server);
        space = workspace.getId();
        project = project("own-work/app");
        connected.saveAndFlush(ConnectedProjectFixtures.connected(space, project));
    }

    @Test
    void shouldPutAStandingApprovalAheadOfALaterCommentAndAWithdrawnOneBehindIt() {
        var change = change(project);
        var approval = new Approval();
        approval.setMergeRequest(change);
        approval.setUser(tutor);
        approval.setApprovedAt(TEN);
        approval = approvals.saveAndFlush(approval);
        note(change, discussion(change, null), tutor, "Follow-up note.", TEN.plusSeconds(120));

        assertThat(own.latestReviews(reader(project), change.getId(), 5))
                .extracting(review -> review.state() + " " + review.dismissed())
                .containsExactly("APPROVED false", "COMMENTED false");

        approval.setWithdrawnAt(TEN.plusSeconds(180));
        approvals.saveAndFlush(approval);

        assertThat(own.latestReviews(reader(project), change.getId(), 5)
                        .getFirst()
                        .state())
                .isEqualTo("COMMENTED");
    }

    @Test
    void shouldGiveTheOpenDiscussionsFirstAndANoteOfAnErasedPersonWithoutItsWords() {
        var change = change(project);
        var resolved = discussion(change, true);
        var open = discussion(change, false);
        note(change, resolved, tutor, "Merge only after the checks run.", TEN);
        note(change, open, null, null, TEN);
        note(change, open, author, "I will rename it.", TEN.plusSeconds(60));
        note(change, null, tutor, "General note.", TEN);

        assertThat(own.threadComments(reader(project), change.getId(), 0, 10))
                .extracting(row -> row.thread().state() + " " + row.comment().body())
                .containsExactly(
                        "UNRESOLVED null", "UNRESOLVED I will rename it.", "RESOLVED Merge only after the checks run.");
        assertThat(own.comments(change.getId(), 0, 10))
                .extracting(comment -> comment.body())
                .containsExactly("General note.");
    }

    @Test
    void shouldGiveOnlyTheStoredOpenIssuesOfTheSameProjectAsClosingIssues() {
        var other = project("own-work/other");
        connected.saveAndFlush(ConnectedProjectFixtures.connected(space, other));
        var shown = issue(project, 1);
        var secret = issue(project, 2);
        secret.setConfidential(true);
        var deleted = issue(project, 3);
        deleted.setDeletedAt(TEN);
        var change = change(project);
        change.getClosingIssues()
                .addAll(List.of(shown, issues.saveAndFlush(secret), issues.saveAndFlush(deleted), issue(other, 4)));
        mergeRequests.saveAndFlush(change);

        assertThat(own.closingIssues(space, reader(project, other), change.getId(), 10))
                .extracting(closing -> closing.work().id())
                .containsExactly(shown.getId());
    }

    @Test
    void shouldGiveAChangeInAnyStateOnlyToItsAuthorAndOnlyFromAProjectTheWorkspaceFollows() {
        var elsewhere = project("own-work/not-followed");
        var merged = change(project);
        merged.setState(MergeRequest.State.MERGED);
        merged.setMergedAt(TEN);
        mergeRequests.saveAndFlush(merged);
        var deleted = change(project);
        deleted.setDeletedAt(TEN);
        mergeRequests.saveAndFlush(deleted);
        var notFollowed = change(elsewhere);
        var reader = reader(project, elsewhere);

        assertThat(own.change(space, reader, merged.getId()))
                .hasValueSatisfying(change -> assertThat(change.merged()).isTrue());
        assertThat(own.openChanges(space, reader, 10)).isEmpty();
        assertThat(own.change(space, reader, deleted.getId())).isEmpty();
        assertThat(own.change(space, reader, notFollowed.getId())).isEmpty();
        assertThat(own.change(space, readerOf(tutor, project), merged.getId())).isEmpty();
        assertThat(own.change(space + 1, reader, merged.getId())).isEmpty();
    }

    /** GitLab states no verdict on an older server, so there a standing approval ends the wait. */
    @Test
    void shouldCountAReviewAsAwaitedUntilTheReviewerGaveAVerdict() {
        var asked = asked(Reviewer.State.UNREVIEWED);
        var commented = asked(Reviewer.State.REVIEWED);
        var unstated = asked(null);
        asked(Reviewer.State.APPROVED);
        asked(Reviewer.State.REQUESTED_CHANGES);
        approve(asked(null), null);
        var withdrawn = asked(null);
        approve(withdrawn, TEN);
        var draft = asked(Reviewer.State.UNREVIEWED);
        draft.setDraft(true);
        mergeRequests.saveAndFlush(draft);
        var reader = readerOf(tutor, project);

        assertThat(own.pendingReviewRequests(space, reader))
                .extracting(review -> review.id())
                .containsExactlyInAnyOrder(asked.getId(), commented.getId(), unstated.getId(), withdrawn.getId());
        assertThat(own.counts(space, reader, TEN, TEN, TEN).pendingReviewRequests())
                .isEqualTo(4);
    }

    @Test
    void shouldCountOnlyOpenDiscussionsOnTheCodeAndAMergeByItsTime() {
        var open = change(project);
        note(open, discussion(open, false), tutor, "Open.", TEN);
        note(open, discussion(open, true), tutor, "Resolved.", TEN);
        note(open, null, tutor, "General note.", TEN);
        discussion(open, false);
        for (int day : List.of(2, 9, 20)) {
            var merged = change(project);
            merged.setState(MergeRequest.State.MERGED);
            merged.setMergedAt(TEN.minus(Duration.ofDays(day)));
            mergeRequests.saveAndFlush(merged);
        }

        var counts =
                own.counts(space, reader(project), TEN.minus(Duration.ofDays(14)), TEN.minus(Duration.ofDays(7)), TEN);

        assertThat(counts.unresolvedThreads()).isOne();
        assertThat(counts.openPRs()).isOne();
        assertThat(counts.mergedThisWeek()).isOne();
        assertThat(counts.mergedLastWeek()).isOne();
    }

    /** A merge request that waits for the tutor. */
    private MergeRequest asked(Reviewer.@Nullable State state) {
        var change = change(project);
        var reviewer = new Reviewer(change, tutor);
        reviewer.setState(state);
        reviewers.saveAndFlush(reviewer);
        return change;
    }

    private void approve(MergeRequest change, @Nullable Instant withdrawnAt) {
        var approval = new Approval();
        approval.setMergeRequest(change);
        approval.setUser(tutor);
        approval.setApprovedAt(TEN);
        approval.setWithdrawnAt(withdrawnAt);
        approvals.saveAndFlush(approval);
    }

    private Reader reader(Project... readable) {
        return readerOf(author, readable);
    }

    private Reader readerOf(User person, Project... readable) {
        long connection = WorkspaceTestFixtures.sourceId(space);
        return new Reader(
                Objects.requireNonNull(server.getId()),
                IntegrationKind.GITLAB,
                List.of(person.getId()),
                Arrays.stream(readable)
                        .map(granted -> new Source(connection, granted.getId()))
                        .collect(Collectors.toMap(Function.identity(), source -> Feature.ALL)));
    }

    private User user(String login) {
        return userRepository.saveAndFlush(TestUserFactory.createUser(IDS.incrementAndGet(), login, server));
    }

    private Project project(String path) {
        var stored = new Project();
        stored.setProviderId(Objects.requireNonNull(server.getId()));
        stored.setNativeId(IDS.incrementAndGet());
        stored.setPathWithNamespace(path);
        stored.setWebUrl(server.getServerUrl() + "/" + path);
        return projects.saveAndFlush(stored);
    }

    private MergeRequest change(Project of) {
        long id = IDS.incrementAndGet();
        var stored = new MergeRequest();
        stored.setProviderId(of.getProviderId());
        stored.setNativeId(id);
        stored.setProject(of);
        stored.setAuthor(author);
        stored.setIid((int) id);
        stored.setTitle("Change");
        stored.setState(MergeRequest.State.OPENED);
        stored.setCreatedAt(TEN);
        stored.setUpdatedAt(TEN);
        return mergeRequests.saveAndFlush(stored);
    }

    private GitLabIssue issue(Project of, int iid) {
        var stored = new GitLabIssue();
        stored.setProviderId(of.getProviderId());
        stored.setNativeId(IDS.incrementAndGet());
        stored.setProject(of);
        stored.setIid(iid);
        stored.setTitle("Issue " + iid);
        stored.setState(GitLabIssue.State.OPENED);
        stored.setCreatedAt(TEN);
        stored.setUpdatedAt(TEN);
        return issues.saveAndFlush(stored);
    }

    private Discussion discussion(MergeRequest on, @Nullable Boolean resolved) {
        var stored = Discussion.on(on);
        stored.setNativeId("discussion-" + IDS.incrementAndGet());
        stored.setResolved(resolved);
        stored.setCreatedAt(TEN);
        stored.setUpdatedAt(TEN);
        return discussions.saveAndFlush(stored);
    }

    /** A note in a discussion is on the code, and one without a discussion is a general note. */
    private void note(
            MergeRequest on, @Nullable Discussion in, @Nullable User writer, @Nullable String body, Instant at) {
        var stored = new Note();
        stored.setWork(on);
        stored.setProviderId(on.getProviderId());
        stored.setNativeId(IDS.incrementAndGet());
        stored.setAuthor(writer);
        stored.setBody(body);
        stored.setAuthoredTextErased(body == null);
        if (in != null) {
            stored.setDiscussion(in);
            stored.setNewPath("Main.java");
            stored.setNewLine(3);
        }
        stored.setCreatedAt(at);
        stored.setUpdatedAt(at);
        notes.saveAndFlush(stored);
    }
}
