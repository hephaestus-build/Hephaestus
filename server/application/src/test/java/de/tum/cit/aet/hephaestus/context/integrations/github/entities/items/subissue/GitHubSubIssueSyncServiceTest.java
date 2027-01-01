package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.subissue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository.Related;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmWorkItemIndex;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubRepositoryPagesFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHSubIssuesSummary;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubIssueProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.math.BigInteger;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The GraphQL sub-issue page against rows whose ids are not GitHub's: a row is keyed by (provider,
 * native id) and found by repository and number, never by GitHub's database id as a JPA id.
 */
class GitHubSubIssueSyncServiceTest extends BaseUnitTest {
    @Mock
    private ScmWorkItemIndex index;

    private static final long REPO_ID = 5L;
    private static final long PARENT_ROW_ID = 7L;
    private static final long CHILD_ROW_ID = 8L;
    private static final BigInteger PARENT_GITHUB_ID = BigInteger.valueOf(3_578_400_000L);
    private static final BigInteger CHILD_GITHUB_ID = BigInteger.valueOf(3_578_496_080L);

    @Mock
    private IssueRepository issueRepository;

    @Mock
    private RepositoryRepository repositoryRepository;

    @Mock
    private IdentityProviderLookup identityProviders;

    @Mock
    private SyncTargetProvider syncTargetProvider;

    @Mock
    private GitHubExceptionClassifier exceptionClassifier;

    @Mock
    private SyncSchedulerProperties syncSchedulerProperties;

    @Mock
    private GitHubIssueProcessor issueProcessor;

    @Mock
    private PlatformTransactionManager transactionManager;

    private GitHubSubIssueSyncService service;
    private Repository repository;
    private Issue parent;
    private Issue child;

    @BeforeEach
    void setUp() {
        service = new GitHubSubIssueSyncService(
                issueRepository,
                repositoryRepository,
                identityProviders,
                syncTargetProvider,
                exceptionClassifier,
                syncSchedulerProperties,
                issueProcessor,
                SourceWritesFixture.over(new TransactionTemplate(transactionManager)),
                index,
                mock(ApplicationEventPublisher.class),
                GitHubRepositoryPagesFixture.reads(mock(GitHubContent.class)));
        repository = new Repository();
        repository.setId(REPO_ID);
        repository.setNameWithOwner("acme/web");
        var provider = new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com");
        provider.setId(1L);
        repository.setServerId(Objects.requireNonNull(provider.getId()));
        parent = new Issue();
        parent.setId(PARENT_ROW_ID);
        parent.setNativeId(PARENT_GITHUB_ID.longValue());
        parent.setNumber(19);
        parent.setRepository(repository);
        parent.setTitle("Parent");
        parent.setState(GitHubWork.State.OPEN);
        child = new Issue();
        child.setId(CHILD_ROW_ID);
        child.setNativeId(CHILD_GITHUB_ID.longValue());
        child.setNumber(20);
    }

    @Test
    void shouldLinkAChildToItsParentByRepositoryAndNumberWhenRowIdsAreNotGitHubIds() {
        when(repositoryRepository.findByNameWithOwnerAndServerId("acme/web", 1L))
                .thenReturn(Optional.of(repository));
        when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, 20)).thenReturn(Optional.of(child));
        when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, 19)).thenReturn(Optional.of(parent));
        GHIssue parentNode = issueNode(PARENT_GITHUB_ID, 19);
        GHIssue childNode = issueNode(CHILD_GITHUB_ID, 20);
        childNode.setParent(parentNode);
        GHSubIssuesSummary summary = new GHSubIssuesSummary();
        summary.setTotal(1);
        summary.setCompleted(0);
        parentNode.setSubIssuesSummary(summary);
        List<GHIssue> page = List.of(childNode, parentNode);

        when(index.parent(1L, REPO_ID, CHILD_ROW_ID, null, new Related(PARENT_ROW_ID, REPO_ID), null))
                .thenReturn(new ScmWorkItemIndex.ParentChange(true, null));
        when(index.parent(1L, REPO_ID, PARENT_ROW_ID, null, null, null))
                .thenReturn(new ScmWorkItemIndex.ParentChange(false, null));
        int linked = service.processIssueNodes(page, repository, 1L);

        assertThat(linked).isEqualTo(1);
        verify(index).parent(1L, REPO_ID, CHILD_ROW_ID, null, new Related(PARENT_ROW_ID, REPO_ID), null);
        assertThat(parent.getSubIssuesTotal()).isEqualTo(1);
        verify(issueRepository, never()).findById(anyLong());
        verify(issueProcessor, never()).processStub(any(), any());
    }

    @Test
    void shouldReplaceAnOutdatedPositiveRollupWhenGitHubReportsNoChildren() {
        parent.setSubIssuesTotal(4);
        parent.setSubIssuesCompleted(3);
        when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, 19)).thenReturn(Optional.of(parent));
        GHIssue node = issueNode(PARENT_GITHUB_ID, 19);
        GHSubIssuesSummary summary = new GHSubIssuesSummary();
        summary.setTotal(0);
        summary.setCompleted(0);
        node.setSubIssuesSummary(summary);
        List<GHIssue> page = List.of(node);
        when(index.parent(1L, REPO_ID, PARENT_ROW_ID, null, null, null))
                .thenReturn(new ScmWorkItemIndex.ParentChange(false, null));

        service.processIssueNodes(page, repository, 1L);

        assertThat(parent.getSubIssuesTotal()).isZero();
        assertThat(parent.getSubIssuesCompleted()).isZero();
        verify(issueRepository).save(parent);
    }

    @Test
    void shouldPreserveThePriorRollupWhenGitHubSuppliesNoSummary() {
        parent.setSubIssuesTotal(4);
        parent.setSubIssuesCompleted(3);
        List<GHIssue> page = List.of(issueNode(PARENT_GITHUB_ID, 19));

        service.processIssueNodes(page, repository, 1L);

        assertThat(parent.getSubIssuesTotal()).isEqualTo(4);
        assertThat(parent.getSubIssuesCompleted()).isEqualTo(3);
        verify(issueRepository, never()).save(parent);
    }

    private static GHIssue issueNode(BigInteger fullDatabaseId, int number) {
        GHIssue node = new GHIssue();
        node.setFullDatabaseId(fullDatabaseId);
        node.setNumber(number);
        GHRepository ghRepository = new GHRepository();
        ghRepository.setNameWithOwner("acme/web");
        node.setRepository(ghRepository);
        return node;
    }
}
