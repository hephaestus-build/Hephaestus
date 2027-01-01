package de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.backfill;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncTargetTestBuilder;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient.RequestSpec;
import org.springframework.graphql.client.HttpGraphQlClient;
import reactor.core.publisher.Mono;

class GitHubBackfillRepairTest extends BaseUnitTest {
    @Mock
    private RepositoryRepository repositories;

    @Mock
    private PullRequestRepository pullRequests;

    @Mock
    private IssueRepository issues;

    @Mock
    private GitHubGraphQlClientProvider clients;

    @Mock
    private GitHubSyncProperties properties;

    @Mock
    private SyncTargetProvider state;

    @Mock
    private RepositorySources repositorySources;

    @Mock
    private HttpGraphQlClient client;

    @Mock
    private RequestSpec request;

    @Mock
    private ClientGraphQlResponse response;

    @Mock
    private ClientResponseField field;

    private GitHubBackfillRepair repair;
    private SyncTarget target;

    @BeforeEach
    void setUp() {
        repair = new GitHubBackfillRepair(
                repositories,
                pullRequests,
                issues,
                clients,
                properties,
                state,
                repositorySources,
                SourceWritesFixture.over(new PassThroughTransactionTemplate()));
        target = SyncTargetTestBuilder.syncTarget()
                .id(7L)
                .scopeId(3L)
                .repositoryNameWithOwner("org/repo")
                .pullRequestBackfillHighWaterMark(1000)
                .pullRequestBackfillCheckpoint(0)
                .issueBackfillHighWaterMark(900)
                .issueBackfillCheckpoint(0)
                .build();
        var repo = new Repository();
        repo.setId(8L);
        repo.setNameWithOwner("org/repo");
        when(repositorySources.serverId(3L, IntegrationKind.GITHUB.path())).thenReturn(Optional.of(2L));
        when(repositories.findByNativeIdAndServerId(1L, 2L)).thenReturn(Optional.of(repo));
        lenient().when(pullRequests.countStoredByRepositoryId(8L)).thenReturn(100L);
        lenient().when(clients.forConnection(eq(3L), any(), any())).thenReturn(client);
        lenient().when(client.documentName(anyString())).thenReturn(request);
        lenient().when(request.variable(anyString(), anyString())).thenReturn(request);
        lenient().when(request.execute()).thenReturn(Mono.just(response));
        lenient().when(properties.graphqlTimeout()).thenReturn(Duration.ofSeconds(1));
        lenient().when(response.isValid()).thenReturn(true);
        lenient().when(response.field("repository.pullRequests.totalCount")).thenReturn(field);
    }

    @Test
    void shouldRestartOnlyAfterProviderConfirmsTheGap() {
        when(field.toEntity(Integer.class)).thenReturn(500);
        var fresh = SyncTargetTestBuilder.syncTarget()
                .id(7L)
                .scopeId(3L)
                .repositoryNameWithOwner("org/repo")
                .build();
        when(state.restartCompletedBackfill(eq(3L), eq(7L), anyInt(), anyLong(), eq(false)))
                .thenReturn(Optional.of(fresh));
        assertThat(repair.inspect(target, false)).isEqualTo(fresh);
        verify(state).restartCompletedBackfill(eq(3L), eq(7L), anyInt(), anyLong(), eq(false));
    }

    @ParameterizedTest
    @CsvSource({
        "79,100,true,false",
        "80,100,false,false",
        "0,19,false,false",
        "79,100,true,true",
        "80,100,false,true",
        "99,100,false,true"
    })
    void shouldRestartOnlyForAMaterialProviderGap(long stored, int total, boolean expectedRestart, boolean manual) {
        when(pullRequests.countStoredByRepositoryId(8L)).thenReturn(stored);
        when(field.toEntity(Integer.class)).thenReturn(total);
        var restarted = SyncTargetTestBuilder.syncTarget()
                .id(7L)
                .scopeId(3L)
                .repositoryNameWithOwner("org/repo")
                .build();
        if (expectedRestart)
            when(state.restartCompletedBackfill(eq(3L), eq(7L), anyInt(), anyLong(), eq(false)))
                    .thenReturn(Optional.of(restarted));

        assertThat(repair.inspect(target, manual)).isEqualTo(expectedRestart ? restarted : target);
        if (!expectedRestart)
            verify(state, never()).restartCompletedBackfill(eq(3L), eq(7L), anyInt(), anyLong(), anyBoolean());
    }

    @Test
    void shouldReopenHistoryForUnknownIssueCountsEvenWhenEveryPullRequestIsStored() {
        when(field.toEntity(Integer.class)).thenReturn(100);
        when(issues.existsUnknownCommentCount(3L, 8L)).thenReturn(true);
        var restarted = SyncTargetTestBuilder.syncTarget()
                .id(7L)
                .scopeId(3L)
                .repositoryNameWithOwner("org/repo")
                .build();
        when(state.restartCompletedBackfill(3L, 7L, 100, 100L, true)).thenReturn(Optional.of(restarted));

        assertThat(repair.inspect(target, true)).isEqualTo(restarted);
    }

    @Test
    void shouldReportARefusedUnknownCountRepairInsteadOfAnUnchangedSuccessfulTarget() {
        when(field.toEntity(Integer.class)).thenReturn(100);
        when(issues.existsUnknownCommentCount(3L, 8L)).thenReturn(true);
        when(state.restartCompletedBackfill(3L, 7L, 100, 100L, true)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> repair.inspect(target, true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Historical repair restart was not admitted");
    }

    @Test
    void shouldReportARefusedDiscussionRepairRestartToTheAdminRepositoryLoop() {
        when(field.toEntity(Integer.class)).thenReturn(100);
        when(pullRequests.existsUnfinishedDiscussionRead(8L)).thenReturn(true);
        when(state.restartCompletedBackfill(3L, 7L, 100, 100L, true)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> repair.inspect(target, true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Historical repair restart was not admitted");
    }

    @Test
    void shouldNotTreatSharedIssueNumbersAsMissingPullRequests() {
        when(field.toEntity(Integer.class)).thenReturn(100);
        assertThat(repair.inspect(target, false)).isEqualTo(target);
        assertThat(repair.inspect(target, false)).isEqualTo(target);
        verify(request).execute();
        verify(pullRequests, never()).existsUnfinishedDiscussionRead(anyLong());
        verify(issues, never()).existsUnknownCommentCount(anyLong(), anyLong());
        verify(state, never()).restartCompletedBackfill(eq(3L), eq(7L), anyInt(), anyLong(), anyBoolean());
    }

    @Test
    void shouldLeaveCompletedStateUnchangedWhenProviderFails() {
        when(request.execute()).thenReturn(Mono.error(new IllegalStateException("Unavailable")));
        assertThat(repair.inspect(target, false)).isEqualTo(target);
        verify(state, never()).restartCompletedBackfill(eq(3L), eq(7L), anyInt(), anyLong(), anyBoolean());
    }

    @Test
    void shouldReportMissingStoredRepositoryToTheAdminRepositoryLoop() {
        when(repositories.findByNativeIdAndServerId(1L, 2L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> repair.inspect(target, true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Stored repository not found");
    }

    @Test
    void shouldReportProviderFailureToTheAdminRepositoryLoop() {
        when(request.execute()).thenReturn(Mono.error(new IllegalStateException("Unavailable")));
        assertThatThrownBy(() -> repair.inspect(target, true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Unavailable");
        verify(state, never()).restartCompletedBackfill(eq(3L), eq(7L), anyInt(), anyLong(), anyBoolean());
    }

    @Test
    void shouldLeaveCompletedStateUnchangedOnAdminActionWithoutAProviderGap() {
        when(field.toEntity(Integer.class)).thenReturn(100);
        assertThat(repair.inspect(target, true)).isEqualTo(target);
        verify(state, never()).restartCompletedBackfill(eq(3L), eq(7L), anyInt(), anyLong(), anyBoolean());
    }
}
