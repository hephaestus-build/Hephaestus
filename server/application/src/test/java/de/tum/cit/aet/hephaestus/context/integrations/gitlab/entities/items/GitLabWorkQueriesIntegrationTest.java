package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolWorkPeople.Part;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.Discussion;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.DiscussionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.Note;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.NoteRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProject;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class GitLabWorkQueriesIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private GitLabWorkPeople people;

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

    private long space;
    private long connection;
    private long provider;
    private ProviderUser author;
    private ProviderUser reviewer;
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
        link.setServerId(provider);
        link.setNativeId(project.getNativeId());
        link.setPathWithNamespace(project.getPathWithNamespace());
        followed.saveAndFlush(link);
        request = new MergeRequest();
        request.setServerId(provider);
        request.setNativeId(101L);
        request.setProject(project);
        request.setAuthor(author);
        request.setIid(1);
        request.setTitle("Add tests");
        request.setState(MergeRequest.State.OPENED);
        request.setCreatedAt(Instant.now());
        request.setUpdatedAt(Instant.now());
        request = requests.saveAndFlush(request);
        discussion = Discussion.on(request);
        discussion.setNativeId("discussion");
        discussion.setCreatedAt(Instant.now());
        discussion.setUpdatedAt(Instant.now());
        discussion = discussions.saveAndFlush(discussion);
        note = new Note();
        note.setWork(request);
        note.setServerId(provider);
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
    void theFirstLineNoteNamesACommentAuthor() {
        var changes = List.of(request.getId());
        var reviewers = List.of(reviewer.getId());
        assertThat(people.roles(changes, EnumSet.of(Part.REVIEW))).isEmpty();
        assertThat(people.roles(changes, EnumSet.of(Part.DIFF_COMMENT)))
                .singleElement()
                .satisfies(role -> assertThat(role.userId()).isEqualTo(reviewer.getId()));
        assertThat(people.itemsNaming(reviewers)).contains(request.getId());
        assertThat(people.stored(changes))
                .singleElement()
                .satisfies(row -> assertThat(row.change()).isTrue());
        assertThat(people.reviewsOf(changes)).isEmpty();
        assertThat(people.reviews(List.of(discussion.getId()))).isEmpty();
        assertThat(people.changesWrittenBy(reviewers)).isEmpty();
        assertThat(people.changesWithErasedCommitAuthor(changes)).isEmpty();
        assertThat(people.changesWithUnlinkedCommitAuthor(changes)).isEmpty();
    }

    @Test
    void evidenceBelongsToTheImport() {
        long root = StoredWorkFixtures.selectPlace(space, connection, project.getId())
                .itemId();
        long change = request.getId();
        long item = StoredWorkFixtures.selectWork(space, root, change).itemId();
        assertThat(evidence.work(space, connection, item, "GITLAB", false)).isPresent();
        assertThat(evidence.work(space, connection + 1, item, "GITLAB", false)).isEmpty();
        assertThat(evidence.boundedComments(space, connection, change)).isTrue();
        assertThat(evidence.thread(space, connection, change, discussion.getId()))
                .singleElement()
                .satisfies(row -> assertThat(row.commentId()).isEqualTo(note.getId()));
        assertThat(evidence.thread(space + 1, connection, change, discussion.getId()))
                .isEmpty();
    }

    @Test
    void anAuthorsGrantDoesNotExposeConfidentialIssuesOrUnfollowedProjects() {
        long root = StoredWorkFixtures.selectPlace(space, connection, project.getId())
                .itemId();
        long shown = StoredWorkFixtures.selectWork(space, root, issue(project, 1, false))
                .itemId();
        long hidden = StoredWorkFixtures.selectWork(space, root, issue(project, 2, true))
                .itemId();
        long outside = StoredWorkFixtures.selectWork(space, root, issue(project(11L, "course/other"), 3, false))
                .itemId();
        assertThat(evidence.work(space, connection, shown, "GITLAB", true)).isPresent();
        assertThat(evidence.work(space, connection, hidden, "GITLAB", true)).isEmpty();
        assertThat(evidence.work(space, connection, outside, "GITLAB", true)).isEmpty();
        assertThat(WorkFixtures.withdraw(space, connection, root)).isTrue();
        assertThat(evidence.work(space, connection, shown, "GITLAB", true)).isEmpty();
    }

    private Project project(long nativeId, String path) {
        var row = new Project();
        row.setNativeId(nativeId);
        row.setServerId(provider);
        row.setPathWithNamespace(path);
        row.setWebUrl("https://gitlab.com/" + path);
        return projects.saveAndFlush(row);
    }

    private long issue(Project parent, int iid, boolean confidential) {
        var row = new GitLabIssue();
        row.setNativeId(300L + iid);
        row.setIid(iid);
        row.setServerId(provider);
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
