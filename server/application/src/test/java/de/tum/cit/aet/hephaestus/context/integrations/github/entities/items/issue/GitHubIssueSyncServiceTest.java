package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.contract.Connection.Grant;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecentSyncResult;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubTimelineRecorder;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubRepositoryPagesFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.GitHubIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.GitHubIssueCommentSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

class GitHubIssueSyncServiceTest extends BaseUnitTest {

    @Test
    void shouldUseTheRenewedKeyForTheCommentTailWithoutRepeatingTheIssuePage() {
        var repositories = mock(RepositoryRepository.class);
        var repository = new Repository();
        repository.setId(21L);
        repository.setNameWithOwner("example/repository");
        when(repositories.findById(21L)).thenReturn(Optional.of(repository));
        when(repositories.findByIdWithOrganization(21L)).thenReturn(Optional.of(repository));
        var manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenAnswer(call -> mock(TransactionStatus.class));
        var first = GitHubRepositoryPagesFixture.grant(42L);
        var renewed = new Grant(first.connection(), 0L, 1L);
        var current = new AtomicReference<>(first);
        var writes = SourceWritesFixture.over(
                new TransactionTemplate(manager), () -> ConnectionFencingToken.from(current.get()));
        var properties = mock(GitHubSyncProperties.class);
        var classifier = mock(GitHubExceptionClassifier.class);
        var coordinator = mock(GitHubGraphQlSyncCoordinator.class);
        var calls = new ArrayList<String>();
        var reads = spy(GitHubRepositoryPagesFixture.reads((grant, document, args, waiter) -> {
            calls.add(document);
            assertThat(grant).isEqualTo(document.equals("GetIssueComments") ? renewed : first);
            var body = switch (document) {
                case "GetRepositoryIssueCount" -> """
                        {"repository":{"issues":{"totalCount":1}}}
                        """;
                case "GetRepositoryIssues" -> """
                        {"repository":{"issues":{"nodes":[{"__typename":"Issue","id":"I_1","number":1,"title":"Test","state":"OPEN",
                        "comments":{"totalCount":11,"nodes":[],"pageInfo":{"hasNextPage":true,"endCursor":"tail"}}}],
                        "totalCount":1,"pageInfo":{"hasNextPage":false}}}}
                        """;
                case "GetIssueComments" -> {
                    verify(manager).commit(any());
                    assertThat(args.text()).containsEntry("after", "tail");
                    assertThat(args.numbers()).containsEntry("number", 1);
                    yield """
                            {"repository":{"issue":{"comments":{"nodes":[{"id":"IC_11","fullDatabaseId":"11","body":"tail"}],
                            "totalCount":11,"pageInfo":{"hasNextPage":false}}}}}
                            """;
                }
                default -> throw new AssertionError(document);
            };
            return new GitHubContent.Data(body, List.of());
        }));
        doAnswer(call -> current.get()).when(reads).next(first);
        var issue = new Issue();
        issue.setNumber(1);
        issue.setRepository(repository);
        var issues = mock(GitHubIssueProcessor.class);
        when(issues.process(any(), any())).thenAnswer(call -> {
            current.set(renewed);
            return issue;
        });
        var comments = mock(GitHubIssueCommentProcessor.class);
        var tail = new GitHubIssueCommentSyncService(comments, repositories, writes, reads);
        var sync = new GitHubIssueSyncService(
                repositories,
                reads,
                new GitHubIssuePages(issues, mock(GitHubTimelineRecorder.class), comments),
                tail,
                writes,
                properties,
                new SyncSchedulerProperties(7, "0 0 3 * * *", 15, null, null),
                classifier,
                coordinator);
        assertThat(sync.syncForRepository(42L, 21L, null, null).result()).isEqualTo(SyncResult.completed(1));
        assertThat(calls).containsExactly("GetRepositoryIssueCount", "GetRepositoryIssues", "GetIssueComments");
        verify(comments).process(any(), eq(1), any(), any());
        verify(manager, times(2)).commit(any());
    }

    @Test
    void shouldAbortAtThePageLimitAndReturnWhereTheNextRunResumes() {
        var repositories = mock(RepositoryRepository.class);
        var repository = new Repository();
        repository.setId(21L);
        repository.setNameWithOwner("example/repository");
        when(repositories.findById(21L)).thenReturn(Optional.of(repository));
        var manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        var transactions = new TransactionTemplate(manager);
        var properties = mock(GitHubSyncProperties.class);
        var calls = new AtomicInteger();
        var reads = GitHubRepositoryPagesFixture.reads((grant, document, args, waiter) -> {
            if (document.equals("GetRepositoryIssueCount"))
                return new GitHubContent.Failed(GitHubContent.Failure.UNAVAILABLE);
            int page = calls.incrementAndGet();
            return new GitHubContent.Data("""
                    {"repository":{"issues":{"totalCount":1001,"nodes":[{"__typename":"Issue","number":1}],
                    "pageInfo":{"hasNextPage":true,"endCursor":"page-%d"}}}}
                    """.formatted(page), List.of());
        });
        var service = new GitHubIssueSyncService(
                repositories,
                reads,
                new GitHubIssuePages(
                        mock(GitHubIssueProcessor.class),
                        mock(GitHubTimelineRecorder.class),
                        mock(GitHubIssueCommentProcessor.class)),
                mock(GitHubIssueCommentSyncService.class),
                SourceWritesFixture.over(transactions),
                properties,
                new SyncSchedulerProperties(7, "0 0 3 * * *", 15, null, null),
                mock(GitHubExceptionClassifier.class),
                mock(GitHubGraphQlSyncCoordinator.class));

        RecentSyncResult pass = service.syncForRepository(42L, 21L, null, null);

        assertThat(pass.result().status()).isEqualTo(SyncResult.Status.ABORTED_ERROR);
        assertThat(pass.result().isCompleted()).isFalse();
        assertThat(pass.resumeCursor()).isEqualTo("page-1000");
        assertThat(calls.get()).isEqualTo(1000);
    }
}
