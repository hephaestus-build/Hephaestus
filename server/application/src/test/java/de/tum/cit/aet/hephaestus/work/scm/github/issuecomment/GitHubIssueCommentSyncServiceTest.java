package de.tum.cit.aet.hephaestus.work.scm.github.issuecomment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier.Category;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier.ClassificationResult;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.scm.github.common.listing.GitHubRepositoryPagesFixture;
import de.tum.cit.aet.hephaestus.work.scm.github.issuecomment.dto.GitHubIssueCommentEventDTO.GitHubCommentDTO;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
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
    private GitHubExceptionClassifier exceptionClassifier;

    @Mock
    private GitHubGraphQlSyncCoordinator graphQlSyncHelper;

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
                .when(exceptionClassifier.classifyWithDetails(any()))
                .thenReturn(ClassificationResult.of(Category.UNKNOWN, "test error"));
        lenient()
                .when(repositoryRepository.findByIdWithOrganization(REPO_ID))
                .thenReturn(Optional.of(createRepository()));

        service = new GitHubIssueCommentSyncService(
                commentProcessor,
                exceptionClassifier,
                graphQlSyncHelper,
                repositoryRepository,
                SourceWritesFixture.over(new TransactionTemplate(mock(PlatformTransactionManager.class))),
                GitHubRepositoryPagesFixture.reads(content));
    }

    // Helper methods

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

    @Nested
    class SyncRemainingComments {

        @Test
        void shouldQueryPullRequestRootWhenParentIsPullRequest() {
            PullRequest pr = new PullRequest();
            pr.setId(500L);
            pr.setNumber(NUMBER);
            pr.setRepository(createRepository());
            when(commentProcessor.process(any(), eq(NUMBER), any())).thenReturn(new IssueComment());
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

            int synced =
                    service.syncRemainingComments(SCOPE_ID, pr, "cursor-page-1").count();

            assertThat(synced).isEqualTo(1);
            verify(content).read(eq(grant), eq("GetPullRequestComments"), any(), eq(GitHubContent.Waiter.SYNC));

            ArgumentCaptor<GitHubCommentDTO> captor = ArgumentCaptor.forClass(GitHubCommentDTO.class);
            verify(commentProcessor).process(captor.capture(), eq(NUMBER), any());
            assertThat(captor.getValue().id()).isEqualTo(1001L);
        }

        @Test
        void shouldQueryIssueRootWhenParentIsIssue() {
            Issue issue = new Issue();
            issue.setId(500L);
            issue.setNumber(NUMBER);
            issue.setRepository(createRepository());
            when(commentProcessor.process(any(), eq(NUMBER), any())).thenReturn(new IssueComment());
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
