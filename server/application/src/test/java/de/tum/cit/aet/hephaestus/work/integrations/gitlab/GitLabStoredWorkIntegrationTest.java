package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabWork;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.UnstoredNotes;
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
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ConnectedProject;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.Project;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ProjectVisibility;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.IssueContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ReviewThreadContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** A review captures GitLab's work from GitLab's own tables. No row of this test is in a table of another tool. */
class GitLabStoredWorkIntegrationTest extends BaseIntegrationTest {
    private static final String SERVER = "https://gitlab.example.test";

    @Autowired
    private ScmItemService sources;

    @Autowired
    private StoredWorkReader stored;

    @Autowired
    private ItemIndexService index;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectedProjectRepository connected;

    @Autowired
    private ProjectRepository projects;

    @Autowired
    private GitLabIssueRepository issues;

    @Autowired
    private MergeRequestRepository mergeRequests;

    @Autowired
    private ApprovalRepository approvals;

    @Autowired
    private DiscussionRepository discussions;

    @Autowired
    private NoteRepository notes;

    @Autowired
    private UserRepository users;

    @Autowired
    private JdbcTemplate jdbc;

    private long workspaceId;
    private long connectionId;
    private long providerId;
    private Project project;
    private ItemRef root;
    private User author;
    private User reviewer;

    @BeforeEach
    void connectAProject() {
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, SERVER)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, SERVER)));
        providerId = Objects.requireNonNull(provider.getId());
        String slug = "stored-" + UUID.randomUUID();
        var workspace = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.gitLabPatWorkspace(slug).withSlug(slug),
                SERVER,
                ThreadLocalRandom.current().nextLong(1_000_000, Integer.MAX_VALUE));
        workspaceId = workspace.getId();
        connectionId = WorkspaceTestFixtures.sourceId(workspaceId);
        author = users.saveAndFlush(TestUserFactory.createUser(nativeId(), "author-" + UUID.randomUUID(), provider));
        reviewer =
                users.saveAndFlush(TestUserFactory.createUser(nativeId(), "reviewer-" + UUID.randomUUID(), provider));
        project = projects.saveAndFlush(project(slug + "/source"));
        connected.saveAndFlush(connectedProject());
        root = index.importRoot(
                new ItemRegistration(workspaceId, ScmItemEvents.REPOSITORY, project.getId(), null), connectionId);
    }

    @Test
    void shouldCaptureAnIssueWithItsNotesAtTheRevisionThatWasPinned() {
        var issue = issue(9, 1);
        note(issue, null, reviewer, "It fails twice.");
        var pinned = sources.pin(item(ScmItemEvents.ISSUE, issue), null);
        var kinds = Set.of(IssueContentSource.CORE, IssueContentSource.COMMENTS);

        var captured = capture(pinned, kinds);

        assertThat(text(captured)).contains("Read a file twice", "The second read fails.", "It fails twice.");
        assertThat(captured.completeness()).containsEntry(IssueContentSource.COMMENTS, SourceCompleteness.COMPLETE);
        assertThat(captured.captureLimitations()).isEmpty();
        assertThat(text(capture(pinned, kinds))).as("a retry of the capture").isEqualTo(text(captured));

        jdbc.update("UPDATE gitlab.issue SET title = 'Another title' WHERE id = ?", issue.getId());
        assertRefused(pinned, kinds, ItemCaptureCode.VERSION_UNAVAILABLE);
    }

    @Test
    void shouldCaptureAMergeRequestWithTheNotesOnItsLines() {
        var change = mergeRequest(7, true);
        note(change, null, reviewer, "Please look at the names.");
        note(change, discussion(change), reviewer, "This name says nothing.");
        var pinned = sources.pin(item(ScmItemEvents.PULL_REQUEST, change), null);
        var kinds = Set.of(
                PullRequestContentSource.CORE, PullRequestContentSource.COMMENTS, ReviewThreadContentSource.KIND);

        var captured = capture(pinned, kinds);

        assertThat(text(captured)).contains("Close files", "This name says nothing.");
        assertThat(captured.completeness())
                .containsEntry(PullRequestContentSource.COMMENTS, SourceCompleteness.COMPLETE)
                .containsEntry(ReviewThreadContentSource.KIND, SourceCompleteness.COMPLETE);
        assertThat(text(capture(pinned, kinds))).as("a retry of the capture").isEqualTo(text(captured));

        jdbc.update("UPDATE gitlab.merge_request SET head_sha = ? WHERE id = ?", "c".repeat(40), change.getId());
        assertRefused(pinned, kinds, ItemCaptureCode.VERSION_UNAVAILABLE);
    }

    @Test
    void shouldNameTheNotesOfAnIssueThatAreNotStored() {
        var issue = issue(9, 2);
        note(issue, null, reviewer, "One of two.");

        var captured =
                capture(sources.pin(item(ScmItemEvents.ISSUE, issue), null), Set.of(IssueContentSource.COMMENTS));

        assertThat(captured.completeness()).containsEntry(IssueContentSource.COMMENTS, SourceCompleteness.PARTIAL);
        assertThat(captured.captureLimitations())
                .containsEntry(IssueContentSource.COMMENTS, List.of("COMMENTS_NOT_READ_WHOLE"));
    }

    @Test
    void shouldNameTheDiscussionOfAMergeRequestThatWasNotReadWhole() {
        var change = mergeRequest(7, null);

        var captured = capture(
                sources.pin(item(ScmItemEvents.PULL_REQUEST, change), null), Set.of(PullRequestContentSource.COMMENTS));

        assertThat(captured.completeness())
                .containsEntry(PullRequestContentSource.COMMENTS, SourceCompleteness.PARTIAL);
        assertThat(captured.captureLimitations())
                .containsEntry(PullRequestContentSource.COMMENTS, List.of("DISCUSSION_NOT_READ_WHOLE"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldCaptureNothingAfterTheWorkspaceStoppedTheProject(boolean change) {
        var item = change
                ? item(ScmItemEvents.PULL_REQUEST, mergeRequest(7, true))
                : item(ScmItemEvents.ISSUE, issue(9, 0));
        var pinned = sources.pin(item, null);

        jdbc.update("DELETE FROM gitlab.connected_project WHERE workspace_id = ?", workspaceId);

        assertRefused(
                pinned,
                Set.of(change ? PullRequestContentSource.CORE : IssueContentSource.CORE),
                ItemCaptureCode.ITEM_NOT_VISIBLE);
    }

    @Test
    void shouldCaptureNothingOfAnIssueThatBecameConfidential() {
        var issue = issue(9, 0);
        var change = mergeRequest(7, true);
        closes(change, issue);
        var pinned = sources.pin(item(ScmItemEvents.ISSUE, issue), null);

        jdbc.update("UPDATE gitlab.issue SET confidential = TRUE WHERE id = ?", issue.getId());

        assertRefused(pinned, Set.of(IssueContentSource.CORE), ItemCaptureCode.ITEM_REMOVED);
        assertThat(stored.closedBy(change.getId())).isEmpty();
        assertThat(stored.issues(project.getId(), List.of(9))).isEmpty();
    }

    @Test
    void shouldReadTheIssuesThatAMergeRequestClosesAndNoMergeRequestAsAnIssue() {
        // GitLab numbers issues and merge requests apart, so both can have the number 7.
        var closed = issue(7, 0);
        var other = issue(10, 0);
        var change = mergeRequest(7, true);
        closes(change, closed);

        assertThat(stored.closedBy(change.getId()))
                .extracting(found -> found.work().id())
                .containsExactly(closed.getId());
        assertThat(stored.issues(project.getId(), List.of(7, 10)))
                .extracting(found -> found.work().id())
                .containsExactlyInAnyOrder(closed.getId(), other.getId());
        assertThat(stored.changesNumbered(project.getId(), List.of(7, 10))).isEmpty();
    }

    @Test
    void shouldReadAnApprovalAndADiscussionOfAnotherPersonAsReviews() {
        var change = mergeRequest(7, true);
        var approval = new Approval();
        approval.setMergeRequest(change);
        approval.setUser(reviewer);
        approval.setApprovedAt(Instant.now());
        approval = approvals.saveAndFlush(approval);
        var theirs = discussion(change);
        note(change, theirs, reviewer, "Why not reuse the reader?");
        note(change, theirs, author, "I shall.");
        note(change, discussion(change), author, "A note to myself.");

        assertThat(stored.reviewsOf(change.getId()))
                .extracting(StoredReview::id, StoredReview::state)
                .containsExactlyInAnyOrder(
                        tuple(approval.getId(), StoredReview.State.APPROVED),
                        tuple(theirs.getId(), StoredReview.State.COMMENTED));
    }

    private void assertRefused(ItemSnapshot pinned, Set<SourceKind> kinds, ItemCaptureCode code) {
        assertThatThrownBy(() -> capture(pinned, kinds))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(code));
    }

    private CaptureContribution capture(ItemSnapshot pinned, Set<SourceKind> kinds) {
        return sources.capture(pinned, new CaptureRequest(UUID.randomUUID(), UUID.randomUUID(), 1, kinds, "3.4.0", 3));
    }

    private static String text(CaptureContribution captured) {
        return captured.files().entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(file -> file.getKey() + "\n" + new String(file.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("\n"));
    }

    private ItemRef item(ItemKind kind, GitLabWork work) {
        return index.upsert(new ItemRegistration(workspaceId, kind, work.getId(), root.itemId()));
    }

    private void closes(MergeRequest change, GitLabIssue issue) {
        jdbc.update(
                "INSERT INTO gitlab.merge_request_closing_issue (merge_request_id, issue_id) VALUES (?, ?)",
                change.getId(),
                issue.getId());
    }

    private GitLabIssue issue(int iid, int notesCount) {
        var issue = new GitLabIssue();
        issue.setProviderId(providerId);
        issue.setNativeId(nativeId());
        issue.setProject(project);
        issue.setIid(iid);
        issue.setTitle("Read a file twice");
        issue.setDescription("The second read fails.");
        issue.setState(GitLabIssue.State.OPENED);
        issue.setAuthor(author);
        issue.setWebUrl(project.getWebUrl() + "/-/issues/" + iid);
        issue.setUserNotesCount(notesCount);
        issue.setDiscussionsUnstoredNotes(UnstoredNotes.NONE);
        issue.setCreatedAt(Instant.now());
        issue.setUpdatedAt(Instant.now());
        return issues.saveAndFlush(issue);
    }

    private MergeRequest mergeRequest(int iid, @Nullable Boolean readWhole) {
        var change = new MergeRequest();
        change.setProviderId(providerId);
        change.setNativeId(nativeId());
        change.setProject(project);
        change.setIid(iid);
        change.setTitle("Close files");
        change.setDescription("Closes each file after the read.");
        change.setState(MergeRequest.State.OPENED);
        change.setAuthor(author);
        change.setWebUrl(project.getWebUrl() + "/-/merge_requests/" + iid);
        change.setHeadSha("a".repeat(40));
        change.setBaseSha("b".repeat(40));
        change.setSourceBranch("topic");
        change.setTargetBranch("main");
        change.setDiscussionsReadWhole(readWhole);
        change.setDiscussionsUnstoredNotes(readWhole == null ? null : UnstoredNotes.NONE);
        change.setCreatedAt(Instant.now());
        change.setUpdatedAt(Instant.now());
        return mergeRequests.saveAndFlush(change);
    }

    private Discussion discussion(MergeRequest change) {
        var discussion = Discussion.on(change);
        discussion.setNativeId(UUID.randomUUID().toString().replace("-", ""));
        discussion.setCreatedAt(Instant.now());
        return discussions.saveAndFlush(discussion);
    }

    /** A note of a discussion is on a line of the changes; one without a discussion is on the work itself. */
    private void note(GitLabWork work, @Nullable Discussion discussion, User writer, String body) {
        var note = new Note();
        note.setProviderId(providerId);
        note.setNativeId(nativeId());
        note.setWork(work);
        note.setAuthor(writer);
        note.setBody(body);
        note.setCreatedAt(Instant.now());
        note.setUpdatedAt(Instant.now());
        if (discussion != null) {
            note.setDiscussion(discussion);
            note.setNewPath("Files.java");
            note.setNewLine(3);
            note.setCommitSha("a".repeat(40));
        }
        notes.saveAndFlush(note);
    }

    private Project project(String path) {
        var created = new Project();
        created.setNativeId(nativeId());
        created.setProviderId(providerId);
        created.setName("source");
        created.setPathWithNamespace(path);
        created.setWebUrl(SERVER + "/" + path);
        created.setDefaultBranch("main");
        created.setVisibility(ProjectVisibility.PUBLIC);
        return created;
    }

    private ConnectedProject connectedProject() {
        var row = new ConnectedProject();
        row.setWorkspaceId(workspaceId);
        row.setConnectionId(connectionId);
        row.setProviderId(providerId);
        row.setPathWithNamespace(project.getPathWithNamespace());
        row.setNativeId(project.getNativeId());
        return row;
    }

    private static long nativeId() {
        return ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
    }
}
