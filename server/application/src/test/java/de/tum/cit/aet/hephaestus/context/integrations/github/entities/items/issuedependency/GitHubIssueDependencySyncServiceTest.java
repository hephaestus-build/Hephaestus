package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuedependency;

import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmWorkItemIndex;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubRepositoryPagesFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubIssueProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.SyncMetadata;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("unit")
class GitHubIssueDependencySyncServiceTest {

    @Test
    void shouldFailBeforeTransportAndTimestampWhenCanonicalGitHubProviderIsMissing() {
        var providers = mock(IdentityProviderLookup.class);
        var repositories = mock(RepositoryRepository.class);
        var targets = mock(SyncTargetProvider.class);
        var content = mock(GitHubContent.class);
        when(targets.getSyncMetadata(eq(1L), any()))
                .thenReturn(Optional.of(new SyncMetadata(1L, "Workspace", "owner", null, null, null)));
        when(targets.getSyncTargetsForScope(1L, IntegrationKind.GITHUB))
                .thenReturn(List.of(mock(SyncTargetProvider.SyncTarget.class)));
        when(providers.findId(IdentityProviderType.GITHUB, PersonSourceNamespace.GITHUB_DEFAULT_URL))
                .thenReturn(Optional.empty());
        var service = new GitHubIssueDependencySyncService(
                mock(IssueRepository.class),
                repositories,
                providers,
                targets,
                mock(GitHubExceptionClassifier.class),
                mock(SyncSchedulerProperties.class),
                mock(GitHubIssueProcessor.class),
                SourceWritesFixture.over(new TransactionTemplate(mock(PlatformTransactionManager.class))),
                mock(ScmWorkItemIndex.class),
                GitHubRepositoryPagesFixture.reads(content));

        assertThatIllegalStateException()
                .isThrownBy(() -> service.syncDependenciesForScope(1L))
                .withMessage("IdentityProvider not found for type=GITHUB, serverUrl=https://github.com");

        verifyNoInteractions(content, repositories);
        verify(targets, never()).updateScopeSyncTimestamp(anyLong(), any(), any(), any());
    }
}
