package de.tum.cit.aet.hephaestus.integration.core.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.FeedbackNotSentException;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.FeedbackTarget;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.SummaryHandle;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.SummaryWriter;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.integration.scm.ScmPersonSourceIdentityContributor;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.FileItemDescriptor;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.IssueItemDescriptor;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.PullRequestReviewItemDescriptor;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.RepositoryItemDescriptor;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.ScmItemAccess;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.ScmRepositoryAccess;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.integration.scm.feedback.ScmFeedbackFixtures;
import de.tum.cit.aet.hephaestus.integration.scm.feedback.ScmFeedbackTargetResolver;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.work.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemRef;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.HttpGraphQlClient;
import reactor.core.publisher.Mono;

abstract class ScmManifestContractTest extends ItemReadContractTest implements EventIntakeContract {
    @Override
    public abstract IntegrationManifest manifest();

    private final ConnectionService connections = mock(ConnectionService.class);
    private final RepositoryRepository repositories = mock(RepositoryRepository.class);
    private final ScmItemAccess items = mock(ScmItemAccess.class);
    private final ScmRepositoryAccess access =
            new ScmRepositoryAccess(connections, items, repositories, List.of(), mock(GitRepositoryManager.class));

    record Summary(SummaryWriter writer, SummaryHandle handle) {}

    abstract Summary summary(ScmFeedbackTargetResolver targets, HttpGraphQlClient client);

    private Repository monitoredRepository(Connection connection) {
        var repository = TestEntities.repository(SOURCE, "owner/repo");
        repository.setProvider(new IdentityProvider(IdentityProviderType.from(connection.getKind()), origin()));
        when(repositories.isMonitored(WORKSPACE, SOURCE)).thenReturn(true);
        when(connections.findActive(WORKSPACE, connection.getKind())).thenReturn(Optional.of(connection));
        return repository;
    }

    @Override
    Read readableItem(Connection connection) {
        var repository = monitoredRepository(connection);
        when(repositories.findById(SOURCE)).thenReturn(Optional.of(repository));
        var reader = new ScmItemSourceAccess(
                items,
                mock(ItemIndexService.class),
                repositories,
                mock(PullRequestReviewRepository.class),
                access,
                mock(ScmPersonSourceIdentityContributor.class),
                mock(PersonProcessingSuppression.class),
                mock(PersonIdentityResolver.class),
                mock(AccountDirectory.class));
        return new Read(
                reader,
                ScmItemEvents.REPOSITORY,
                denial -> {
                    switch (denial) {
                        case ITEM_WITHDRAWN ->
                            when(repositories.isMonitored(WORKSPACE, SOURCE)).thenReturn(false);
                        case SUSPENDED ->
                            when(connections.findActive(WORKSPACE, connection.getKind()))
                                    .thenReturn(Optional.empty());
                        case FOREIGN_INSTANCE ->
                            repository.setProvider(new IdentityProvider(
                                    IdentityProviderType.from(connection.getKind()), "https://other.example"));
                        case OTHER_WORKSPACE ->
                            when(repositories.isMonitored(WORKSPACE + 1, SOURCE))
                                    .thenReturn(false);
                    }
                },
                () -> verify(repositories, never()).save(any()));
    }

    @Test
    void shouldRefuseToRepeatAnUnconfirmedEditThroughAReplacementConnection() {
        var repository = monitoredRepository(activeConnection(11L));
        var integration = access.authorize(WORKSPACE, repository);
        var pull = TestEntities.pullRequest(31L, 42, "Change");
        pull.setRepository(repository);
        var pulls = mock(PullRequestRepository.class);
        when(pulls.findByIdWithAuthorAndRepository(31L)).thenReturn(Optional.of(pull));
        var item = new ItemRef(WORKSPACE, 17L, ScmItemEvents.PULL_REQUEST, 31L, 16L, null);
        var target = new FeedbackTarget(
                item, integration, ScmVersion.pullRequest("a".repeat(40), "b".repeat(40), "Change", null));
        var targets = new ScmFeedbackTargetResolver(
                items,
                mock(IssueRepository.class),
                pulls,
                mock(PullRequestReviewRepository.class),
                repositories,
                connections);
        var client = mock(HttpGraphQlClient.class);
        var request = mock(GraphQlClient.RequestSpec.class);
        when(client.documentName(any())).thenReturn(request);
        when(request.variable(any(), any())).thenReturn(request);
        when(request.execute()).thenReturn(Mono.empty());
        var summary = summary(targets, client);
        var content = ScmFeedbackFixtures.summary("Check this change.", null);

        var receipt = summary.writer().updateSummary(target, summary.handle(), content);
        assertThat(receipt.copyId()).isEqualTo(content.copyId());
        assertThat(receipt.kind()).isEqualTo(CopyUpdateKind.TRANSIENT);
        assertThat(receipt.externalRef()).isNull();

        // Same workspace, provider, instance key and origin. Only the connection row changed.
        when(connections.findActive(WORKSPACE, manifest().kind())).thenReturn(Optional.of(activeConnection(12L)));
        assertThatThrownBy(() -> summary.writer().updateSummary(target, summary.handle(), content))
                .isInstanceOf(FeedbackNotSentException.class)
                .hasMessageContaining("connection changed");
        verify(request).execute();
    }

    @Test
    void shouldDeclareSubmittedReviewEventsAndDeliveryOnTheirOwnItemKind() {
        var contribution = manifest().reviewContribution();
        assertThat(contribution.observes())
                .contains(ScmItemEvents.PULL_REQUEST_REVIEW, ScmItemEvents.REPOSITORY, ScmItemEvents.FILE);
        assertThat(contribution.raises())
                .containsEntry(ScmItemEvents.PULL_REQUEST_REVIEW, Set.of(ScmItemEvents.PULL_REQUEST_REVIEW_SUBMITTED));
        assertThat(contribution.raises().get(ScmItemEvents.PULL_REQUEST))
                .doesNotContain(ScmItemEvents.PULL_REQUEST_REVIEW_SUBMITTED);
        assertThat(contribution.delivers())
                .containsEntry(
                        ScmItemEvents.PULL_REQUEST_REVIEW, Set.of(CopyCapability.SUMMARY, CopyCapability.LINE_NOTE));
    }

    @Test
    void shouldDeliverNothingOnAnIssueAndKeepPullRequestCopies() {
        var delivers = manifest().reviewContribution().delivers();
        assertThat(delivers).doesNotContainKey(ScmItemEvents.ISSUE);
        assertThat(delivers)
                .containsEntry(ScmItemEvents.PULL_REQUEST, Set.of(CopyCapability.SUMMARY, CopyCapability.LINE_NOTE));
        assertThat(new IssueItemDescriptor().copyCapabilities())
                .as("an issue keeps its private feedback and takes no copy on the work")
                .containsExactlyInAnyOrder(CopyCapability.PRACTICE_PAGE, CopyCapability.CONVERSATION);
    }

    @Override
    public List<ItemDescriptor> descriptors() {
        return List.of(
                new PullRequestItemDescriptor(),
                new IssueItemDescriptor(),
                new PullRequestReviewItemDescriptor(),
                new RepositoryItemDescriptor(),
                new FileItemDescriptor());
    }
}
