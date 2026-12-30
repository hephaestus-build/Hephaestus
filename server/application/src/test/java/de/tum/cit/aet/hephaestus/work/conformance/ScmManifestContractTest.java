package de.tum.cit.aet.hephaestus.work.conformance;

import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.token;
import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.withProviderAccountId;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Answers.CALLS_REAL_METHODS;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.people.People;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.ScmCommentTargetResolver;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.ScmFeedbackFixtures;
import de.tum.cit.aet.hephaestus.delivery.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackNotSentException;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryCommentWriter;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryReceipt;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityKind;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.scm.ScmPersonSourceIdentityContributor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.FileItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.IssueItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestReviewItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.RepositoryItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmMonitoredRepositoryQuery;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmRepositoryAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitCredentials;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.spi.ActivityWord;
import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import java.util.Arrays;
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

    private final ActiveConnections connections = mock(ActiveConnections.class, CALLS_REAL_METHODS);
    private final RepositoryRepository repositories = mock(RepositoryRepository.class);
    private final ScmItemAccess items = mock(ScmItemAccess.class);
    private final IdentityProviderLookup providers = mock(IdentityProviderLookup.class);
    private final ScmRepositoryAccess access = new ScmRepositoryAccess(
            connections,
            items,
            repositories,
            new GitCredentials(List.of()),
            mock(GitRepositoryManager.class),
            providers);

    record Summary(SummaryCommentWriter writer, SummaryReceipt handle) {}

    abstract Summary summary(ScmCommentTargetResolver targets, HttpGraphQlClient client);

    private static ActiveConnection source(Connection connection, String serverUrl) {
        return withProviderAccountId(
                token(connection.getKind(), connection.getId(), serverUrl), connection.getProviderAccountId());
    }

    private Repository monitoredRepository(Connection connection) {
        var repository = TestEntities.repository(SOURCE, "owner/repo");
        repository.setProviderId(1L);
        when(providers.findById(1L))
                .thenReturn(Optional.of(new IdentityProviderLookup.Provider(
                        1L, connection.getKind().scmProviderType(), origin())));
        when(repositories.monitors(WORKSPACE, connection.getId(), SOURCE)).thenReturn(true);
        when(connections.findActive(WORKSPACE, connection.getId()))
                .thenReturn(Optional.of(source(connection, origin())));
        return repository;
    }

    @Override
    Read readableItem(Connection connection) {
        var repository = monitoredRepository(connection);
        when(repositories.findById(SOURCE)).thenReturn(Optional.of(repository));
        var index = mock(ItemIndexService.class);
        var reader = new ScmItemSourceAccess(
                items,
                index,
                repositories,
                mock(PullRequestReviewRepository.class),
                access,
                mock(ScmPersonSourceIdentityContributor.class),
                mock(Removals.class),
                mock(SourceSuppressions.class),
                mock(PersonIdentityResolver.class),
                mock(People.class));
        return new Read(
                reader,
                ScmItemEvents.REPOSITORY,
                denial -> {
                    switch (denial) {
                        case ITEM_WITHDRAWN ->
                            when(repositories.monitors(WORKSPACE, connection.getId(), SOURCE))
                                    .thenReturn(false);
                        case DISCONNECTED ->
                            when(connections.findActive(WORKSPACE, connection.getId()))
                                    .thenReturn(Optional.empty());
                        case FOREIGN_INSTANCE ->
                            when(providers.findById(1L))
                                    .thenReturn(Optional.of(new IdentityProviderLookup.Provider(
                                            1L, connection.getKind().scmProviderType(), "https://other.example")));
                        case OTHER_WORKSPACE ->
                            when(repositories.monitors(WORKSPACE + 1, connection.getId(), SOURCE))
                                    .thenReturn(false);
                    }
                },
                () -> verify(repositories, never()).save(any()));
    }

    @Test
    void shouldRefuseARepositoryWhenTheActiveSourceHasNoOrigin() {
        var connection = activeConnection(11L);
        var repository = monitoredRepository(connection);
        var invalid = source(connection, "not a server");
        when(connections.findActive(WORKSPACE, connection.getId())).thenReturn(Optional.of(invalid));
        when(connections.activeSources(WORKSPACE)).thenReturn(List.of(invalid));

        assertThatThrownBy(() -> access.authorize(WORKSPACE, connection.getId(), repository))
                .isInstanceOf(ItemCaptureException.class)
                .hasMessage("Repository belongs to another provider instance");

        var row = mock(ScmItemQueryRepository.MonitorRow.class);
        when(row.getServerUrl()).thenReturn(origin());
        var queries = mock(ScmItemQueryRepository.class);
        when(queries.monitored(
                        WORKSPACE,
                        connection.getId(),
                        ScmItemEvents.REPOSITORY.value(),
                        manifest().kind().name()))
                .thenReturn(List.of(row));
        assertThat(new ScmMonitoredRepositoryQuery(queries, connections).repositories(WORKSPACE))
                .isEmpty();
        verify(row).getServerUrl();
    }

    @Test
    void shouldRefuseToRepeatAnUnconfirmedEditThroughAReplacementConnection() {
        var original = activeConnection(11L);
        var repository = monitoredRepository(original);
        var peer = source(activeConnection(12L), origin());
        when(connections.findActive(WORKSPACE, 12L)).thenReturn(Optional.of(peer));
        when(connections.activeSources(WORKSPACE)).thenReturn(List.of(peer, source(original, origin())));
        var integration = access.authorize(WORKSPACE, original.getId(), repository);
        assertThat(integration).isEqualTo(original.toRef());
        var item = new ItemRef(WORKSPACE, 17L, ScmItemEvents.PULL_REQUEST, 31L, 16L, null);
        String base = "a".repeat(40), head = "b".repeat(40);
        String subject =
                "owner/repo" + (IntegrationKind.GITLAB.equals(manifest().kind()) ? "!" : "#") + 42;
        var reviewedVersion = ScmVersion.pullRequest(base, head, "Change", null);
        var target = new CommentTarget(
                        new CommentTarget.Item(
                                item.workspaceId(), item.itemId(), item.kind().value()),
                        integration,
                        new CommentTarget.Version(reviewedVersion.value(), reviewedVersion.baseVersion()))
                .at(new CommentTarget.Place(origin(), subject, 42L, base, head));
        var targets = new ScmCommentTargetResolver(connections);
        assertThat(targets.serverUrl(target, manifest().kind())).isEqualTo(origin());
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
        when(connections.findActive(WORKSPACE, original.getId())).thenReturn(Optional.empty());
        when(connections.activeSources(WORKSPACE)).thenReturn(List.of(peer));
        assertThatThrownBy(() -> summary.writer().updateSummary(target, summary.handle(), content))
                .isInstanceOf(FeedbackNotSentException.class)
                .hasMessageContaining("connection is unavailable");
        verify(request).execute();
    }

    @Test
    void shouldDeclareSubmittedReviewEventsAndDeliveryOnTheirOwnItemKind() {
        var contribution = manifest().reviewContribution();
        assertThat(contribution.observes())
                .contains(ScmItemEvents.PULL_REQUEST_REVIEW, ScmItemEvents.REPOSITORY, ScmItemEvents.FILE);
        assertThat(contribution.raises())
                .containsKey(ScmItemEvents.PULL_REQUEST_REVIEW_SUBMITTED)
                .doesNotContainKey(ScmItemEvents.ISSUE_DELETED);
        assertThat(contribution.delivers())
                .containsEntry(
                        ScmItemEvents.PULL_REQUEST_REVIEW, Set.of(CopyCapability.SUMMARY, CopyCapability.LINE_NOTE));
    }

    @Test
    void shouldNameEveryActivityThatTheReadsSend() {
        assertThat(manifest().activityWords())
                .extracting(ActivityWord::code)
                .containsExactlyInAnyOrderElementsOf(
                        Arrays.stream(ActivityKind.values()).map(Enum::name).toList());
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
