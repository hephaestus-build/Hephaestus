package de.tum.cit.aet.hephaestus.work.integrations.gitlab.common;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssueProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuecomment.GitLabIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabHeadPipeline;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabMergeRequestProcessor;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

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
    private GitLabIssueCommentProcessor notes;

    @Autowired
    private IssueRepository issueRepository;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private JdbcTemplate jdbc;

    private Repository repository;
    private Workspace workspace;
    private long providerId;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://gitlab.example.com")
                .orElseGet(() -> providers.save(
                        new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.example.com")));
        providerId = Objects.requireNonNull(provider.getId());
        repository = new Repository();
        repository.setNativeId(990001L);
        repository.setName("widgets");
        repository.setNameWithOwner("acme/widgets");
        repository.setHtmlUrl("https://gitlab.example.com/acme/widgets");
        repository.setVisibility(Repository.Visibility.PRIVATE);
        repository.setPushedAt(Instant.parse(CREATED));
        repository.setCreatedAt(Instant.parse(CREATED));
        repository.setUpdatedAt(Instant.parse(CREATED));
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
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
    void shouldStoreNoNoteButTheEmptyRowWhenASyncNamesItsErasedAuthor() {
        issues.processFromSync(issue(null), context());
        Issue parent = issueRepository
                .findByRepositoryIdAndNumber(repository.getId(), IID)
                .orElseThrow();
        erase();

        var stored = notes.processFromSync(
                new GitLabIssueCommentProcessor.SyncNoteData(
                        4001L,
                        "The note's words",
                        "https://gitlab.example.com/acme/widgets/-/issues/5#note_4001",
                        AUTHOR_GID,
                        "sam",
                        "Sam Example",
                        null,
                        null,
                        false,
                        CREATED,
                        CREATED),
                parent,
                providerId,
                workspace.getId(),
                null,
                CommentRead.UNCONFIRMED);

        assertThat(stored).isNull();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM issue_comment WHERE issue_id=?", Long.class, parent.getId()))
                .isZero();
        assertEmptyAuthorRow();
    }

    private void erase() {
        databaseTestUtils.erase(providerId, Long.toString(AUTHOR), null);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM \"user\" WHERE native_id=? AND provider_id=?",
                        Long.class,
                        AUTHOR,
                        providerId))
                .as("the mirror never held the person")
                .isZero();
    }

    private void assertErasedItem(String type) {
        assertThat(jdbc.queryForMap(
                        "SELECT author_id,title,body,html_url,authored_text_erased FROM issue"
                                + " WHERE repository_id=? AND issue_type=? AND number=?",
                        repository.getId(),
                        type,
                        IID))
                .containsEntry("author_id", null)
                .containsEntry("title", "Erased work")
                .containsEntry("body", null)
                .containsEntry("html_url", null)
                .containsEntry("authored_text_erased", true);
    }

    private void assertEmptyAuthorRow() {
        Map<String, @Nullable Object> row = jdbc.queryForMap(
                "SELECT id,login,name,email,avatar_url,html_url FROM \"user\" WHERE native_id=? AND provider_id=?",
                AUTHOR,
                providerId);
        assertThat(row)
                .containsEntry("login", "erased:" + row.get("id"))
                .containsEntry("name", null)
                .containsEntry("email", null)
                .containsEntry("avatar_url", "")
                .containsEntry("html_url", "");
    }

    private ProcessingContext context() {
        return ProcessingContext.forSync(workspace.getId(), repository, IdentityProviderType.GITLAB);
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
