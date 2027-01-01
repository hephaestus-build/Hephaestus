package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabNoteProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabHeadPipeline;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestProcessor;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A sync that names an erased author whom the mirror never held (#6208). Each author lookup stores that person's empty
 * row, so the item trigger recognizes the author. A lookup that stores no row leaves the item with no author at all,
 * and the trigger then keeps its text.
 */
@Tag("integration")
class GitLabSyncOfErasedAuthorIntegrationTest extends BaseIntegrationTest {

    private static final String CREATED = "2026-03-01T10:00:00Z";
    private static final int IID = 5;
    private static final long AUTHOR = 90001L;
    private static final String AUTHOR_GID = "gid://gitlab/User/" + AUTHOR;

    @Autowired
    private GitLabIssueProcessor issues;

    @Autowired
    private GitLabMergeRequestProcessor mergeRequests;

    @Autowired
    private GitLabNoteProcessor notes;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private GitLabIssueRepository issueRepository;

    @Autowired
    private ProjectRepository repositories;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private Project repository;
    private Workspace workspace;
    private long serverId;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://gitlab.example.com")
                .orElseGet(() -> providers.save(
                        new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.example.com")));
        serverId = Objects.requireNonNull(provider.getId());
        repository = new Project();
        repository.setNativeId(990001L);
        repository.setName("widgets");
        repository.setPathWithNamespace("acme/widgets");
        repository.setWebUrl("https://gitlab.example.com/acme/widgets");
        repository.setCreatedAt(Instant.parse(CREATED));
        repository.setUpdatedAt(Instant.parse(CREATED));
        repository.setServerId(Objects.requireNonNull(provider.getId()));
        repository = repositories.save(repository);
        workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("gitlab-erased-author"));
    }

    @Test
    void shouldStoreAnIssueWithoutItsTextWhenASyncNamesItsErasedAuthor() {
        erase();

        issues.processFromSync(issue(AUTHOR_GID), context());

        assertErasedItem("ISSUE");
        assertEmptyAuthorRow();
    }

    @Test
    void shouldStoreAMergeRequestWithoutItsTextWhenASyncNamesItsErasedAuthor() {
        erase();

        mergeRequests.processFromSync(mergeRequest(), context());

        assertErasedItem("PULL_REQUEST");
        assertEmptyAuthorRow();
    }

    @Test
    void shouldStoreNoNoteWhenASyncNamesItsErasedAuthor() {
        issues.processFromSync(issue(null), context());
        GitLabIssue parent = issueRepository
                .findByProject_IdAndIidAndDeletedAtIsNull(repository.getId(), IID)
                .orElseThrow();
        erase();

        var data = new GitLabNoteProcessor.NoteData(
                4001L,
                "The note's words",
                "https://gitlab.example.com/acme/widgets/-/issues/5#note_4001",
                AUTHOR,
                Instant.parse(CREATED),
                Instant.parse(CREATED),
                null,
                null);
        var author = new GitLabUserLookup(AUTHOR_GID, "sam", "Sam Example", null, null, null, false);
        var result = transactions.execute(
                status -> notes.storeRead(data, parent, author, context().event(), CommentRead.UNCONFIRMED));

        assertThat(result).isEqualTo(new GitLabNoteProcessor.Result(GitLabNoteProcessor.Outcome.WITHHELD, null));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM gitlab.note WHERE issue_id=?", Long.class, parent.getId()))
                .isZero();
    }

    private void erase() {
        databaseTestUtils.erase(serverId, Long.toString(AUTHOR), null);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_user WHERE native_number=? AND server_id=?",
                        Long.class,
                        AUTHOR,
                        serverId))
                .as("the mirror never held the person")
                .isZero();
    }

    private void assertErasedItem(String type) {
        String query = type.equals("ISSUE")
                ? "SELECT author_id,title,description,web_url,authored_text_erased FROM gitlab.issue WHERE project_id=? AND iid=?"
                : "SELECT author_id,title,description,web_url,authored_text_erased FROM gitlab.merge_request WHERE project_id=? AND iid=?";
        assertThat(jdbc.queryForMap(query, repository.getId(), IID))
                .containsEntry("author_id", null)
                .containsEntry("title", "Erased work")
                .containsEntry("description", null)
                .containsEntry("web_url", null)
                .containsEntry("authored_text_erased", true);
    }

    private void assertEmptyAuthorRow() {
        Map<String, @Nullable Object> row = jdbc.queryForMap(
                "SELECT id,login,name,email,avatar_url,html_url FROM provider_user WHERE native_number=? AND server_id=?",
                AUTHOR,
                serverId);
        assertThat(row)
                .containsEntry("login", "erased:" + row.get("id"))
                .containsEntry("name", null)
                .containsEntry("email", null)
                .containsEntry("avatar_url", "")
                .containsEntry("html_url", "");
    }

    private ProcessingContext context() {
        return ProcessingContext.forSync(workspace.getId(), repository);
    }

    private static GitLabIssueProcessor.SyncIssueData issue(@Nullable String authorGlobalId) {
        boolean named = authorGlobalId != null;
        return new GitLabIssueProcessor.SyncIssueData(
                "gid://gitlab/Issue/1001",
                Integer.toString(IID),
                "The issue's title",
                "The issue's words",
                "opened",
                false,
                "https://gitlab.example.com/acme/widgets/-/issues/" + IID,
                CREATED,
                CREATED,
                null, // closedAt
                authorGlobalId,
                named ? "sam" : null,
                named ? "Sam Example" : null,
                null, // authorAvatarUrl
                null, // authorWebUrl
                null, // authorBot
                0,
                null, // syncLabels
                null, // syncAssignees
                null, // milestone
                null, // typeName
                null); // closedAsDuplicateOfGid
    }

    private static GitLabMergeRequestProcessor.SyncMergeRequestData mergeRequest() {
        return new GitLabMergeRequestProcessor.SyncMergeRequestData(
                "gid://gitlab/MergeRequest/2002",
                Integer.toString(IID),
                "The merge request's title",
                "The merge request's words",
                "opened",
                false,
                null, // mergeable
                null, // detailedMergeStatus
                null, // approved
                "https://gitlab.example.com/acme/widgets/-/merge_requests/" + IID,
                CREATED,
                CREATED,
                null, // closedAt
                null, // mergedAt
                null, // commitCount
                null, // additions
                null, // deletions
                null, // fileCount
                "feature",
                "main",
                "a".repeat(40), // diffHeadSha
                null, // baseSha
                null, // mergeCommitSha
                null, // discussionLocked
                0, // commentsCount
                AUTHOR_GID,
                "sam",
                "Sam Example",
                null, // authorAvatarUrl
                null, // authorWebUrl
                null, // authorPublicEmail
                null, // authorBot
                null, // mergeUserGlobalId
                null,
                null,
                null,
                null,
                null,
                null,
                null, // syncLabels
                null, // syncAssignees
                null, // syncReviewers
                null, // syncApprovers
                null, // syncParticipants
                null, // milestone
                GitLabHeadPipeline.NOT_CAPTURED,
                null, // closingIssues
                null); // approvalRows
    }
}
