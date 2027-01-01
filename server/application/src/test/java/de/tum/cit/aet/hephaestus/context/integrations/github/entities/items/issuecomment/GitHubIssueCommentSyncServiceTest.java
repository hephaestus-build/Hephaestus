package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationRefusedException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubRepositoryPagesFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.dto.GitHubIssueCommentEventDTO.GitHubCommentDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Unit tests for {@link GitHubIssueCommentSyncService}.
 * <p>
 * Covers the tail-pagination path shared by issues and pull requests. A PR's conversation comments
 * are the same {@code IssueComment} entity as an issue's, but GitHub exposes them under a different
 * root: {@code repository.issue(number:)} does not resolve pull requests, so a PR must be queried
 * via {@code repository.pullRequest(number:)}. Sending a PR down the issue query would silently
 * return nothing — permanently losing the comments, since the issue_comment webhook is the only
 * other source and is not redeliverable.
 */
class GitHubIssueCommentSyncServiceTest extends BaseUnitTest {

    @Mock
    private GitHubContent content;

    @Mock
    private GitHubIssueCommentProcessor commentProcessor;

    @Mock
    private RepositoryRepository repositoryRepository;

    private GitHubIssueCommentSyncService service;

    private static final Long SCOPE_ID = 100L;
    private static final Long REPO_ID = 7L;
    private static final int NUMBER = 42;
    private static final String NAME_WITH_OWNER = "test-org/test-repo";

    @BeforeEach
    void setUp() {
        lenient()
                .when(repositoryRepository.findByIdWithOrganization(REPO_ID))
                .thenReturn(Optional.of(createRepository()));

        service = new GitHubIssueCommentSyncService(
                commentProcessor,
                repositoryRepository,
                SourceWritesFixture.over(new TransactionTemplate(mock(PlatformTransactionManager.class))),
                GitHubRepositoryPagesFixture.reads(content));
    }

    private static GitHubContent.Data commentPage(String parent, String head, boolean more) {
        return new GitHubContent.Data("""
            {"repository":{"%s":{"headRefOid":"%s","comments":{"nodes":[{"id":"IC_%3$d","fullDatabaseId":"%3$d","body":"/hephaestus review",
            "createdAt":"2026-01-01T00:00:00Z","updatedAt":"2026-01-01T00:00:00Z"}],"totalCount":2,
            "pageInfo":{"hasNextPage":%4$b,"endCursor":"second"}}}}}
            """.formatted(parent, head, more ? 1001 : 1002, more), List.of());
    }

    private Repository createRepository() {
        Repository repository = new Repository();
        repository.setId(REPO_ID);
        repository.setNameWithOwner(NAME_WITH_OWNER);
        return repository;
    }

    @Test
    void shouldRefuseMissingRepositoryBeforeFetchingRemainingComments() {
        Issue issue = new Issue();
        issue.setNumber(NUMBER);
        issue.setRepository(createRepository());
        when(repositoryRepository.findByIdWithOrganization(REPO_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() ->
                        service.syncIssueComments(GitHubRepositoryPagesFixture.grant(SCOPE_ID), issue, "embedded-page"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Repository no longer exists during comment sync");
        verifyNoInteractions(content);
    }

    @Test
    void shouldStopAfterTwoCommentRequestsWhenTheCursorReturnsToTheStart() {
        var issue = new Issue();
        issue.setNumber(NUMBER);
        issue.setRepository(createRepository());
        var cursors = new ArrayList<@Nullable String>();
        when(commentProcessor.process(any(), eq(NUMBER), any(), any())).thenReturn(new IssueComment());
        when(content.read(any(), eq("GetIssueComments"), any(), any())).thenAnswer(call -> {
            GitHubContent.Arguments args = call.getArgument(2);
            cursors.add(args.text().get("after"));
            return new GitHubContent.Data(
                    """
                    {"repository":{"issue":{"comments":{"nodes":[{"id":"IC_%1$d","fullDatabaseId":"%1$d","body":"tail",
                    "createdAt":"2026-01-01T00:00:00Z","updatedAt":"2026-01-01T00:00:00Z"}],"totalCount":3,
                    "pageInfo":{"hasNextPage":true,"endCursor":"%2$s"}}}}}
                    """.formatted(1000 + cursors.size(), cursors.size() == 1 ? "second" : "first"), List.of());
        });

        var result = service.syncIssueComments(GitHubRepositoryPagesFixture.grant(SCOPE_ID), issue, "first");

        assertThat(cursors).containsExactly("first", "second");
        assertThat(result).isEqualTo(SyncResult.completedWithWarnings(2));
        verify(commentProcessor, times(2)).process(any(), eq(NUMBER), any(), any());
    }

    @Nested
    class SyncRemainingComments {

        @Test
        void shouldRecoverOnlyTheCommandReadAtTheStoredHead() {
            var pr = new PullRequest();
            pr.setId(500L);
            pr.setNumber(NUMBER);
            pr.setRepository(createRepository());
            pr.setHeadRefOid("b".repeat(40));
            when(content.read(any(), eq("GetPullRequestComments"), any(), eq(GitHubContent.Waiter.SYNC)))
                    .thenReturn(commentPage("pullRequest", "b".repeat(40), true))
                    .thenReturn(commentPage("pullRequest", "c".repeat(40), false));
            when(commentProcessor.process(any(), eq(NUMBER), any(), any())).thenReturn(new IssueComment());

            assertThat(service.syncRemainingComments(SCOPE_ID, pr, "cursor-page-1", true)
                            .count())
                    .isEqualTo(2);
            var reads = ArgumentCaptor.forClass(CommentRead.class);
            verify(commentProcessor, times(2)).process(any(), eq(NUMBER), any(), reads.capture());
            var at = Instant.now();
            assertThat(reads.getAllValues())
                    .extracting(read -> read.canRecover(1001L, "/hephaestus review", at, at, pr.getHeadRefOid()))
                    .containsExactly(true, false);
        }

        @Test
        void shouldQueryPullRequestRootWhenParentIsPullRequest() {
            PullRequest pr = new PullRequest();
            pr.setId(500L);
            pr.setNumber(NUMBER);
            pr.setRepository(createRepository());
            when(commentProcessor.process(any(), eq(NUMBER), any(), any())).thenReturn(new IssueComment());
            var grant = GitHubRepositoryPagesFixture.grant(SCOPE_ID);
            when(content.read(eq(grant), eq("GetPullRequestComments"), any(), eq(GitHubContent.Waiter.SYNC)))
                    .thenAnswer(call -> {
                        GitHubContent.Arguments args = call.getArgument(2);
                        assertThat(args.text()).containsEntry("after", "cursor-page-1");
                        assertThat(args.numbers()).containsEntry("number", NUMBER);
                        return new GitHubContent.Data("""
                        {"repository":{"pullRequest":{"comments":{"nodes":[{"id":"IC_1001","fullDatabaseId":"1001","body":"tail",
                        "createdAt":"2026-01-01T00:00:00Z","updatedAt":"2026-01-01T00:00:00Z"}],"totalCount":1,
                        "pageInfo":{"hasNextPage":false}}}}}
                        """, List.of());
                    });

            int synced = service.syncRemainingComments(SCOPE_ID, pr, "cursor-page-1", true)
                    .count();

            assertThat(synced).isEqualTo(1);
            verify(content).read(eq(grant), eq("GetPullRequestComments"), any(), eq(GitHubContent.Waiter.SYNC));

            ArgumentCaptor<GitHubCommentDTO> captor = ArgumentCaptor.forClass(GitHubCommentDTO.class);
            verify(commentProcessor).process(captor.capture(), eq(NUMBER), any(), any());
            assertThat(captor.getValue().id()).isEqualTo(1001L);
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void shouldStoreTheConversationPrefixBeforeReportingARefusedInstallation(boolean pull) {
            GitHubWork work = pull ? new PullRequest() : new Issue();
            work.setId(500L);
            work.setNumber(NUMBER);
            work.setRepository(createRepository());
            String document = pull ? "GetPullRequestComments" : "GetIssueComments";
            when(content.read(any(), eq(document), any(), eq(GitHubContent.Waiter.SYNC)))
                    .thenReturn(commentPage(pull ? "pullRequest" : "issue", "", true))
                    .thenReturn(new GitHubContent.Failed(new GitHubContent.Refused(17L)));

            assertThatThrownBy(() -> {
                        if (work instanceof PullRequest pr)
                            service.syncRemainingComments(SCOPE_ID, pr, "cursor-page-1", true);
                        else if (work instanceof Issue issue)
                            service.syncIssueComments(
                                    GitHubRepositoryPagesFixture.grant(SCOPE_ID), issue, "cursor-page-1");
                    })
                    .isInstanceOfSatisfying(
                            InstallationRefusedException.class,
                            failure -> assertThat(failure.getInstallationId()).isEqualTo(17L));

            verify(content, times(2)).read(any(), eq(document), any(), any());
            verify(commentProcessor).process(any(), eq(NUMBER), any(), any());
        }

        @Test
        void shouldQueryIssueRootWhenParentIsIssue() {
            Issue issue = new Issue();
            issue.setId(500L);
            issue.setNumber(NUMBER);
            issue.setRepository(createRepository());
            when(commentProcessor.process(any(), eq(NUMBER), any(), any())).thenReturn(new IssueComment());
            var grant = GitHubRepositoryPagesFixture.grant(SCOPE_ID);
            when(content.read(eq(grant), eq("GetIssueComments"), any(), eq(GitHubContent.Waiter.SYNC)))
                    .thenAnswer(call -> {
                        GitHubContent.Arguments args = call.getArgument(2);
                        assertThat(args.text()).containsEntry("after", "cursor-page-1");
                        assertThat(args.numbers()).containsEntry("number", NUMBER);
                        return new GitHubContent.Data("""
                        {"repository":{"issue":{"comments":{"nodes":[{"id":"IC_2001","fullDatabaseId":"2001","body":"tail",
                        "createdAt":"2026-01-01T00:00:00Z","updatedAt":"2026-01-01T00:00:00Z"}],"totalCount":1,
                        "pageInfo":{"hasNextPage":false}}}}}
                        """, List.of());
                    });

            int synced = service.syncIssueComments(GitHubRepositoryPagesFixture.grant(SCOPE_ID), issue, "cursor-page-1")
                    .count();

            assertThat(synced).isEqualTo(1);
            verify(content).read(eq(grant), eq("GetIssueComments"), any(), eq(GitHubContent.Waiter.SYNC));
        }
    }
}
