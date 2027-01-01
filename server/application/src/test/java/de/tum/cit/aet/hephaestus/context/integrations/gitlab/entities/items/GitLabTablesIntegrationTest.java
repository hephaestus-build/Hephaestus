package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabNotes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabWork;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.UnstoredNotes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.Discussion;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.DiscussionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.Note;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.NoteRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.dto.GitLabNoteEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.ApprovalRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProject;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectVisibility;
import de.tum.cit.aet.hephaestus.context.queries.ItemIndexService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** A connected project with people, and the rows that a test of GitLab's own tables starts from. */
@Tag("integration")
public abstract class GitLabTablesIntegrationTest extends BaseIntegrationTest implements ServiceWorkspace {
    @Override
    public long serviceWorkspaceId() {
        return workspaceId;
    }

    private static final String SERVER = "https://gitlab.example.org";

    @Autowired
    protected ItemIndexService index;

    @Autowired
    protected IdentityProviderRepository providers;

    @Autowired
    protected ConnectionRepository connections;

    @Autowired
    protected WorkspaceRepository workspaces;

    @Autowired
    protected ConnectedProjectRepository connected;

    @Autowired
    protected ProjectRepository projects;

    @Autowired
    protected GitLabIssueRepository issues;

    @Autowired
    protected MergeRequestRepository mergeRequests;

    @Autowired
    protected ApprovalRepository approvals;

    @Autowired
    protected DiscussionRepository discussions;

    @Autowired
    protected NoteRepository notes;

    @Autowired
    protected ProviderUserRepository users;

    @Autowired
    @FixtureSql.Rows
    protected JdbcTemplate jdbc;

    /** The shared spy of the clients. Only {@link #answerWith} gives it an answer. */
    @Autowired
    private ConnectionClients clients;

    protected long workspaceId;
    protected long connectionId;
    protected long serverId;
    protected Project project;
    protected ItemRef root;
    protected ProviderUser author;
    protected ProviderUser reviewer;

    @BeforeEach
    void connectAProject() {
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, SERVER)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, SERVER)));
        serverId = Objects.requireNonNull(provider.getId());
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
        root = StoredWorkFixtures.selectPlace(workspaceId, connectionId, project.getId());
    }

    /** GitLab shows the note as the event tells it. A delivery reads the discussion before it tells anyone of the note. */
    protected void answerWith(GitLabNoteEventDTO event) {
        var note = Objects.requireNonNull(event.objectAttributes());
        if (note.authorId() == null || note.noteableId() == null || note.discussionId() == null) return;
        long noteable = note.noteableId();
        var live = new GitLabNotes.Discussion(
                note.discussionId(),
                List.of(new GitLabNotes.Note(
                        note.id(),
                        new GitLabNotes.Author(note.authorId(), false),
                        note.note(),
                        false,
                        false,
                        noteable,
                        Instant.now())));
        var receiver = new Requests.Receiver(workspaceId, connectionId);
        Requests.Transport transport = mock();
        when(transport.principal())
                .thenReturn(new Requests.Principal(workspaceId, connectionId, serverId, "gitlab", "", "1"));
        when(transport.read(eq(GitLabNotes.DISCUSSIONS), any())).thenReturn(List.of(live));
        when(transport.read(eq(GitLabWorkRequests.REVISION), any())).thenAnswer(call -> {
            GitLabWorkRequests.Subject work = call.getArgument(1);
            return new GitLabWorkRequests.Revision(
                    noteable, work.project(), work.iid(), "opened", null, false, false, false, null, null, null);
        });
        doReturn(new Requests.ConnectionClient(
                        receiver, transport, Set.of(GitLabNotes.DISCUSSIONS, GitLabWorkRequests.REVISION)))
                .when(clients)
                .open(receiver);
    }

    protected ItemRef item(ItemKind kind, GitLabWork work) {
        return StoredWorkFixtures.selectWork(workspaceId, root.itemId(), work.getId());
    }

    protected GitLabIssue issue(int iid, int notesCount) {
        var issue = new GitLabIssue();
        issue.setServerId(serverId);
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

    protected MergeRequest mergeRequest(int iid, @Nullable Boolean readWhole) {
        var change = new MergeRequest();
        change.setServerId(serverId);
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

    protected Discussion discussion(MergeRequest change) {
        var discussion = Discussion.on(change);
        discussion.setNativeId(UUID.randomUUID().toString().replace("-", ""));
        discussion.setCreatedAt(Instant.now());
        return discussions.saveAndFlush(discussion);
    }

    /** A note of a discussion is on a line of the changes; one without a discussion is on the work itself. */
    protected void note(GitLabWork work, @Nullable Discussion discussion, ProviderUser writer, String body) {
        var note = new Note();
        note.setServerId(serverId);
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

    protected Project project(String path) {
        var created = new Project();
        created.setNativeId(nativeId());
        created.setServerId(serverId);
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
        row.setServerId(serverId);
        row.setPathWithNamespace(project.getPathWithNamespace());
        row.setNativeId(project.getNativeId());
        return row;
    }

    protected static long nativeId() {
        return ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
    }
}
