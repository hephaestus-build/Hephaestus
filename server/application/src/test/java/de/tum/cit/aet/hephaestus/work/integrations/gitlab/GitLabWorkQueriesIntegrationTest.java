package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.Discussion;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.DiscussionRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.Note;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.NoteRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ConnectedProject;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.Project;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Source;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.IssueLimits;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Reader;
import de.tum.cit.aet.hephaestus.work.spi.ToolWorkPeople.Part;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class GitLabWorkQueriesIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private GitLabWorkPeople people;

    @Autowired
    private GitLabOwnWork own;

    @Autowired
    private GitLabChangeEvidence evidence;

    @Autowired
    private ProjectRepository projects;

    @Autowired
    private ConnectedProjectRepository followed;

    @Autowired
    private MergeRequestRepository requests;

    @Autowired
    private GitLabIssueRepository issues;

    @Autowired
    private DiscussionRepository discussions;

    @Autowired
    private NoteRepository notes;

    @Autowired
    private ItemIndexService index;

    private long space;
    private long connection;
    private long provider;
    private User author;
    private User reviewer;
    private Project project;
    private MergeRequest request;
    private Discussion discussion;
    private Note note;

    @BeforeEach
    void followOneProject() {
        var server = ensureGitLabProvider();
        provider = Objects.requireNonNull(server.getId());
        author = userRepository.save(TestUserFactory.createUser(701L, "writer", server));
        reviewer = userRepository.save(TestUserFactory.createUser(702L, "reader", server));
        var workspace = createWorkspace("course", "Course", "course", AccountType.ORG, persistUser("owner"));
        connectActivitySource(workspace, server);
        space = Objects.requireNonNull(workspace.getId());
        connection = WorkspaceTestFixtures.sourceId(space);
        project = project(10L, "course/app");
        var link = new ConnectedProject();
        link.setWorkspaceId(space);
        link.setConnectionId(connection);
        link.setProviderId(provider);
        link.setNativeId(project.getNativeId());
        link.setPathWithNamespace(project.getPathWithNamespace());
        followed.saveAndFlush(link);
        request = new MergeRequest();
        request.setProviderId(provider);
        request.setNativeId(101L);
        request.setProject(project);
        request.setAuthor(author);
        request.setIid(1);
        request.setTitle("Add tests");
        request.setState(MergeRequest.State.OPENED);
        request.setCreatedAt(Instant.now());
        request.setUpdatedAt(Instant.now());
        request = requests.saveAndFlush(request);
        discussion = new Discussion(request);
        discussion.setNativeId("discussion");
        discussion.setCreatedAt(Instant.now());
        discussion.setUpdatedAt(Instant.now());
        discussion = discussions.saveAndFlush(discussion);
        note = new Note();
        note.setWork(request);
        note.setProviderId(provider);
        note.setNativeId(201L);
        note.setAuthor(reviewer);
        note.setDiscussion(discussion);
        note.setNewPath("Test.java");
        note.setNewLine(3);
        note.setBody("Check zero too");
        note.setCreatedAt(Instant.now());
        note.setUpdatedAt(Instant.now());
        note = notes.saveAndFlush(note);
    }

    @Test
    void theFirstLineNoteNamesTheReviewer() {
        var changes = List.of(request.getId());
        var reviewers = List.of(reviewer.getId());
        assertThat(people.roles(changes, EnumSet.of(Part.REVIEW)))
                .singleElement()
                .satisfies(role -> assertThat(role.userId()).isEqualTo(reviewer.getId()));
        assertThat(people.itemsNaming(reviewers)).contains(request.getId());
        assertThat(people.stored(changes))
                .singleElement()
                .satisfies(row -> assertThat(row.change()).isTrue());
        assertThat(people.reviewsOf(changes)).containsExactly(discussion.getId());
        assertThat(people.reviews(List.of(discussion.getId())))
                .singleElement()
                .satisfies(row -> assertThat(row.changeId()).isEqualTo(request.getId()));
        assertThat(people.changesWrittenBy(reviewers)).isEmpty();
        assertThat(people.changesWithErasedCommitAuthor(changes)).isEmpty();
        assertThat(people.changesWithUnlinkedCommitAuthor(changes)).isEmpty();
    }

    @Test
    void evidenceBelongsToTheImport() {
        long root = index.importRoot(
                        new ItemRegistration(space, ScmItemEvents.REPOSITORY, project.getId(), null, null), connection)
                .itemId();
        long change = request.getId();
        long item = index.upsert(new ItemRegistration(space, ScmItemEvents.PULL_REQUEST, change, root, null))
                .itemId();
        assertThat(evidence.work(space, connection, item, "GITLAB", false)).isPresent();
        assertThat(evidence.work(space, connection + 1, item, "GITLAB", false)).isEmpty();
        assertThat(evidence.boundedComments(space, connection, change)).isTrue();
        assertThat(evidence.thread(space, connection, change, discussion.getId()))
                .singleElement()
                .satisfies(row -> assertThat(row.commentId()).isEqualTo(note.getId()));
        assertThat(evidence.thread(space + 1, connection, change, discussion.getId()))
                .isEmpty();
        long secret = issue(project, 2, true);
        long hidden = index.upsert(new ItemRegistration(space, ScmItemEvents.ISSUE, secret, root, null))
                .itemId();
        assertThat(evidence.work(space, connection, hidden, "GITLAB", true)).isEmpty();
    }

    @Test
    void anAuthorsGrantDoesNotExposeConfidentialIssuesOrUnfollowedProjects() {
        var other = project(11L, "course/other");
        long shown = issue(project, 1, false);
        long secret = issue(project, 2, true);
        long outside = issue(other, 3, false);
        var reader = new Reader(
                provider,
                IntegrationKind.GITLAB,
                List.of(author.getId()),
                Map.of(
                        new Source(connection, project.getId()),
                        Feature.ALL,
                        new Source(connection, other.getId()),
                        Feature.ALL));
        var limits = new IssueLimits(5, 5, 5);
        var now = Instant.now();
        assertThat(own.tools()).containsExactly(IntegrationKind.GITLAB);
        assertThat(own.counts(space, reader, now.minusSeconds(120), now.minusSeconds(60), now)
                        .openIssues())
                .isEqualTo(1L);
        assertThat(own.recentIssues(space, reader, 5))
                .extracting(row -> row.work().id())
                .containsExactly(shown);
        assertThat(own.activity(space, reader, now.minusSeconds(60), 5, 5).issues())
                .extracting(row -> row.id())
                .containsExactly(shown);
        assertThat(own.issue(space, reader, shown, limits)).isPresent();
        assertThat(own.issue(space, reader, secret, limits)).isEmpty();
        assertThat(own.issue(space, reader, outside, limits)).isEmpty();
        assertThat(own.assignedOpenIssues(space, reader)).isEmpty();
        assertThat(own.pendingReviewRequests(space, reader)).isEmpty();
        long change = request.getId();
        assertThat(own.openChanges(space, reader, 5)).hasSize(1);
        assertThat(own.recentChanges(space, reader, 5))
                .extracting(row -> row.work().id())
                .containsExactly(change);
        assertThat(own.change(space, reader, change)).isPresent();
        assertThat(own.latestReviews(reader, change, 5)).hasSize(1);
        assertThat(own.comments(change, 0, 5)).isEmpty();
        assertThat(own.threadComments(reader, change, 0, 5)).hasSize(1);
        assertThat(own.closingIssues(space, reader, change, 5)).isEmpty();
        assertThat(own.content(space, reader, change, 5, 5)).isNotNull();
    }

    private Project project(long nativeId, String path) {
        var row = new Project();
        row.setNativeId(nativeId);
        row.setProviderId(provider);
        row.setPathWithNamespace(path);
        row.setWebUrl("https://gitlab.com/" + path);
        return projects.saveAndFlush(row);
    }

    private long issue(Project parent, int iid, boolean confidential) {
        var row = new GitLabIssue();
        row.setNativeId(300L + iid);
        row.setIid(iid);
        row.setProviderId(provider);
        row.setProject(parent);
        row.setAuthor(author);
        row.setTitle("Issue " + iid);
        row.setConfidential(confidential);
        row.setState(GitLabIssue.State.OPENED);
        row.setCreatedAt(Instant.now());
        row.setUpdatedAt(Instant.now());
        return issues.saveAndFlush(row).getId();
    }
}
