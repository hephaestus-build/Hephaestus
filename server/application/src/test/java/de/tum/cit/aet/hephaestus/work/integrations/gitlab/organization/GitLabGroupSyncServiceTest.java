package de.tum.cit.aet.hephaestus.work.integrations.gitlab.organization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlResponseHandler.HandleResult;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabGroupResponse;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabPageInfo;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabProjectResponse;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.repository.GitLabProjectProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabOrganizationLinkService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore.Result;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.ReadersRead;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.RepositoryReads;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.HttpGraphQlClient;
import reactor.core.publisher.Mono;

@Tag("unit")
class GitLabGroupSyncServiceTest extends BaseUnitTest {

    private final GitLabProjectAdmission projectAdmission = mock(GitLabProjectAdmission.class);

    private static final long TEST_PROVIDER_ID = 100L;

    @Mock
    private GitLabGraphQlClientProvider graphQlClientProvider;

    @Mock
    private GitLabGraphQlResponseHandler responseHandler;

    @Mock
    private GitLabGroupProcessor groupProcessor;

    @Mock
    private GitLabProjectProcessor projectProcessor;

    @Mock
    private IdentityProviderLookup identityProviders;

    @Mock
    private GitLabOrganizationLinkService organizationLinkService;

    private final GitLabSyncProperties gitLabProperties = new GitLabSyncProperties(
            Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ofMillis(10)); // fast throttle for tests

    private GitLabGroupSyncService service;
    private GitLabProjectAdmission.ConnectionRead originalConnection;

    @BeforeEach
    void setUp() {
        originalConnection = GitLabAdmissionTestFixtures.connection(projectAdmission, 1L, TEST_PROVIDER_ID, "my-org");
        lenient()
                .when(identityProviders.findId(IdentityProviderType.GITLAB, "https://gitlab.com"))
                .thenReturn(Optional.of(TEST_PROVIDER_ID));

        lenient()
                .when(responseHandler.handle(any(), anyString(), any()))
                .thenReturn(new HandleResult(HandleResult.Action.CONTINUE, null));

        lenient().when(organizationLinkService.connectedGroupId(1L)).thenReturn(Optional.of(1L));

        service = new GitLabGroupSyncService(
                graphQlClientProvider,
                responseHandler,
                groupProcessor,
                projectProcessor,
                gitLabProperties,
                identityProviders,
                projectAdmission,
                organizationLinkService);
    }

    @Nested
    class SyncGroupProjects {

        private Organization org;

        @BeforeEach
        void setUpOrg() {
            org = new Organization();
            org.setId(1L);
        }

        @Test
        void nullGroupPath_returnsAborted() {
            GitLabSyncResult result = service.syncGroupProjects(1L, null, "https://gitlab.com");
            assertThat(result.status()).isEqualTo(GitLabSyncResult.Status.ABORTED_ERROR);
            assertThat(result.synced()).isEmpty();
        }

        @Test
        void blankGroupPath_returnsAborted() {
            GitLabSyncResult result = service.syncGroupProjects(1L, "   ", "https://gitlab.com");
            assertThat(result.status()).isEqualTo(GitLabSyncResult.Status.ABORTED_ERROR);
            assertThat(result.synced()).isEmpty();
        }

        @Test
        void nullGroupOnFirstPage_abortsSyncWithEmptyList() {
            ClientGraphQlResponse resp = mock(ClientGraphQlResponse.class);
            when(resp.isValid()).thenReturn(true);

            ClientResponseField groupField = mock(ClientResponseField.class);
            when(groupField.toEntity(GitLabGroupResponse.class)).thenReturn(DEFAULT_GROUP);
            when(resp.field("group")).thenReturn(groupField);
            answerFor(resp, "gid://gitlab/Group/1");

            HttpGraphQlClient client = mockClient();
            GraphQlClient.RequestSpec requestSpec = mock(GraphQlClient.RequestSpec.class);
            when(client.documentName(anyString())).thenReturn(requestSpec);
            when(requestSpec.variable(anyString(), any())).thenReturn(requestSpec);
            when(requestSpec.execute()).thenReturn(Mono.just(resp));

            when(groupProcessor.processId(any(), anyLong())).thenReturn(null);
            when(graphQlClientProvider.getRateLimitRemaining(1L)).thenReturn(100);

            GitLabSyncResult result = service.syncGroupProjects(1L, "my-org", "https://gitlab.com");

            assertThat(result.status()).isEqualTo(GitLabSyncResult.Status.ABORTED_ERROR);
            assertThat(result.synced()).isEmpty();
            verify(projectProcessor, never()).processGraphQlResponse(any(), any(), anyLong(), any());
        }

        @ParameterizedTest
        @NullSource
        @ValueSource(strings = "gid://gitlab/Group/2")
        void shouldStoreNothingWhenAnotherOrNoGroupAnswersOnThePath(@Nullable String answeredId) {
            var project = createMinimalProject("gid://gitlab/Project/10", "my-org/proj-a", "proj-a");
            var page = mockProjectsPageWithGroup(List.of(project), LAST_PAGE);
            answerFor(page, answeredId);
            mockSequentialExecute(mockClient(), page);
            when(graphQlClientProvider.getRateLimitRemaining(1L)).thenReturn(100);

            var result = service.syncGroupProjects(1L, "my-org", "https://gitlab.com");

            assertThat(result.status()).isEqualTo(GitLabSyncResult.Status.ABORTED_ERROR);
            assertThat(result.synced()).isEmpty();
            verifyNoInteractions(groupProcessor, projectProcessor);
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void shouldKeepTheListingOpenWhenAnotherGroupAnswersForALaterPage(boolean directListing) {
            var first = createMinimalProject("gid://gitlab/Project/10", "my-org/proj-a", "proj-a");
            var foreign = createMinimalProject("gid://gitlab/Project/20", "my-org/proj-b", "proj-b");
            var page = mockProjectsPageWithGroup(
                    List.of(first), directListing ? LAST_PAGE : new GitLabPageInfo(true, "cursor1"));
            var later = mockProjectsPage(List.of(foreign), LAST_PAGE);
            answerFor(later, "gid://gitlab/Group/2");
            mockSequentialExecute(mockClient(), page, later);
            when(groupProcessor.processId(any(), anyLong())).thenReturn(org.getId());
            when(graphQlClientProvider.getRateLimitRemaining(1L)).thenReturn(100);
            when(projectProcessor.processGraphQlResponse(eq(first), any(), anyLong(), any()))
                    .thenReturn(new Result(true, createTestRepository(10L)));

            var result = service.syncGroupProjects(1L, "my-org", "https://gitlab.com");

            assertThat(result.status())
                    .isEqualTo(
                            directListing
                                    ? GitLabSyncResult.Status.COMPLETED_WITH_ERRORS
                                    : GitLabSyncResult.Status.ABORTED_ERROR);
            assertThat(result.synced()).extracting(Repository::getId).containsExactly(10L);
            verify(projectProcessor, never()).processGraphQlResponse(eq(foreign), any(), anyLong(), any());
        }

        @Test
        void emptyGroup_returnsCompleted() {
            ClientGraphQlResponse projectsResp = mockProjectsPageWithGroup(List.of(), LAST_PAGE);

            HttpGraphQlClient client = mockClient();
            mockSequentialExecute(client, projectsResp);
            when(groupProcessor.processId(any(), anyLong())).thenReturn(org.getId());
            when(graphQlClientProvider.getRateLimitRemaining(1L)).thenReturn(100);

            GitLabSyncResult result = service.syncGroupProjects(1L, "my-org", "https://gitlab.com");

            assertThat(result.status()).isEqualTo(GitLabSyncResult.Status.COMPLETED);
            assertThat(result.synced()).isEmpty();
        }

        @Test
        void shouldKeepTheExactWorkspaceUrlForBothListingsWhenAnotherInstanceIsTheDefault() {
            String url = "https://GIT.example.test:443/";
            long providerId = 205L;
            when(identityProviders.findId(IdentityProviderType.GITLAB, url)).thenReturn(Optional.of(providerId));
            var connection = GitLabAdmissionTestFixtures.connection(projectAdmission, 1L, providerId, "my-org");
            var nested = createMinimalProject("gid://gitlab/Project/10", "my-org/sub/a", "a");
            var direct = createMinimalProject("gid://gitlab/Project/20", "my-org/b", "b");
            GitLabAdmissionTestFixtures.discovery(projectAdmission, connection, 10L, "my-org/sub/a", url);
            GitLabAdmissionTestFixtures.discovery(projectAdmission, connection, 20L, "my-org/b", url);
            mockSequentialExecute(
                    mockClient(),
                    mockProjectsPageWithGroup(List.of(nested), LAST_PAGE),
                    mockProjectsPage(List.of(direct), LAST_PAGE));
            when(graphQlClientProvider.getRateLimitRemaining(1L)).thenReturn(100);
            when(groupProcessor.processId(any(), eq(providerId))).thenReturn(org.getId());
            when(projectProcessor.processGraphQlResponse(eq(nested), any(), eq(providerId), any()))
                    .thenReturn(new Result(true, createTestRepository(10L)));
            when(projectProcessor.processGraphQlResponse(eq(direct), any(), eq(providerId), any()))
                    .thenReturn(new Result(true, createTestRepository(20L)));

            var result = service.syncGroupProjects(1L, "my-org", url);

            assertThat(result.synced()).extracting(Repository::getId).containsExactly(10L, 20L);
        }

        @Test
        void singlePage_returnsAllProjects() {
            var proj1 = createMinimalProject("gid://gitlab/Project/10", "my-org/proj-a", "proj-a");
            var proj2 = createMinimalProject("gid://gitlab/Project/20", "my-org/proj-b", "proj-b");

            ClientGraphQlResponse projectsResp = mockProjectsPageWithGroup(List.of(proj1, proj2), LAST_PAGE);

            HttpGraphQlClient client = mockClient();
            mockSequentialExecute(client, projectsResp);
            when(groupProcessor.processId(any(), anyLong())).thenReturn(org.getId());
            when(graphQlClientProvider.getRateLimitRemaining(1L)).thenReturn(100);

            Repository repo1 = createTestRepository(10L);
            Repository repo2 = createTestRepository(20L);
            when(projectProcessor.processGraphQlResponse(eq(proj1), any(), anyLong(), any()))
                    .thenReturn(new Result(true, repo1));
            when(projectProcessor.processGraphQlResponse(eq(proj2), any(), anyLong(), any()))
                    .thenReturn(new Result(true, repo2));

            GitLabSyncResult result = service.syncGroupProjects(1L, "my-org", "https://gitlab.com");

            assertThat(result.status()).isEqualTo(GitLabSyncResult.Status.COMPLETED);
            assertThat(result.synced()).hasSize(2);
            assertThat(result.synced()).extracting(Repository::getId).containsExactly(10L, 20L);
            assertThat(result.projectsSkipped()).isZero();
            assertThat(result.projectsRedacted()).isZero();
            assertThat(result.projectsReconciled()).isZero();
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void shouldCompleteTheListingWhenOneProjectsMetadataIsStale(boolean foundInRecursiveListing) {
            var stale = createMinimalProject(
                    "gid://gitlab/Project/10",
                    foundInRecursiveListing ? "my-org/subgroup/stale" : "my-org/stale",
                    "stale");
            var discovered = createMinimalProject("gid://gitlab/Project/20", "my-org/new", "new");
            var recursive = mockProjectsPageWithGroup(
                    foundInRecursiveListing ? List.of(stale, discovered) : List.of(discovered), LAST_PAGE);
            reportCount(recursive, 2);
            var direct = mockProjectsPage(
                    foundInRecursiveListing ? List.of(discovered) : List.of(stale, discovered), LAST_PAGE);
            mockSequentialExecute(mockClient(), recursive, direct);
            when(groupProcessor.processId(any(), anyLong())).thenReturn(org.getId());
            when(graphQlClientProvider.getRateLimitRemaining(1L)).thenReturn(100);
            when(projectProcessor.processGraphQlResponse(eq(stale), any(), anyLong(), any()))
                    .thenReturn(new Result(false, null));
            var stored = createTestRepository(20L);
            when(projectProcessor.processGraphQlResponse(eq(discovered), any(), anyLong(), any()))
                    .thenReturn(new Result(true, stored));

            var result = service.syncGroupProjects(1L, "my-org", "https://gitlab.com");

            assertThat(result.status()).isEqualTo(GitLabSyncResult.Status.COMPLETED);
            assertThat(result.synced()).containsExactly(stored);
            assertThat(result.projectsSkipped()).isZero();
            verify(projectProcessor).processGraphQlResponse(eq(stale), any(), anyLong(), any());
        }

        @Test
        void multiPage_fetchesAllPages() {
            var proj1 = createMinimalProject("gid://gitlab/Project/10", "my-org/proj-a", "proj-a");
            var proj2 = createMinimalProject("gid://gitlab/Project/20", "my-org/proj-b", "proj-b");

            ClientGraphQlResponse page1 =
                    mockProjectsPageWithGroup(List.of(proj1), new GitLabPageInfo(true, "cursor1"));
            ClientGraphQlResponse page2 = mockProjectsPage(List.of(proj2), new GitLabPageInfo(false, null));

            HttpGraphQlClient client = mockClient();
            mockSequentialExecute(client, page1, page2);
            when(groupProcessor.processId(any(), anyLong())).thenReturn(org.getId());
            when(graphQlClientProvider.getRateLimitRemaining(1L)).thenReturn(100);

            Repository repo1 = createTestRepository(10L);
            Repository repo2 = createTestRepository(20L);
            when(projectProcessor.processGraphQlResponse(eq(proj1), any(), anyLong(), any()))
                    .thenReturn(new Result(true, repo1));
            when(projectProcessor.processGraphQlResponse(eq(proj2), any(), anyLong(), any()))
                    .thenReturn(new Result(true, repo2));

            GitLabSyncResult result = service.syncGroupProjects(1L, "my-org", "https://gitlab.com");

            assertThat(result.status()).isEqualTo(GitLabSyncResult.Status.COMPLETED);
            assertThat(result.synced()).hasSize(2);
            assertThat(result.pagesCompleted()).isEqualTo(2);
        }

        @Test
        void nullProcessorResult_countedAsSkipped() {
            var proj1 = createMinimalProject("gid://gitlab/Project/10", "my-org/proj-a", "proj-a");
            var proj2 = createMinimalProject("gid://gitlab/Project/20", "my-org/proj-b", "proj-b");

            ClientGraphQlResponse projectsResp = mockProjectsPageWithGroup(List.of(proj1, proj2), LAST_PAGE);

            HttpGraphQlClient client = mockClient();
            mockSequentialExecute(client, projectsResp);
            when(groupProcessor.processId(any(), anyLong())).thenReturn(org.getId());
            when(graphQlClientProvider.getRateLimitRemaining(1L)).thenReturn(100);

            Repository repo1 = createTestRepository(10L);
            when(projectProcessor.processGraphQlResponse(eq(proj1), any(), anyLong(), any()))
                    .thenReturn(new Result(true, repo1));
            when(projectProcessor.processGraphQlResponse(eq(proj2), any(), anyLong(), any()))
                    .thenReturn(null);

            GitLabSyncResult result = service.syncGroupProjects(1L, "my-org", "https://gitlab.com");

            assertThat(result.status()).isEqualTo(GitLabSyncResult.Status.COMPLETED_WITH_ERRORS);
            assertThat(result.synced()).hasSize(1);
            assertThat(result.projectsSkipped()).isEqualTo(1);
        }

        @Test
        void processorException_countedAsSkipped() {
            var proj1 = createMinimalProject("gid://gitlab/Project/10", "my-org/proj-a", "proj-a");
            var proj2 = createMinimalProject("gid://gitlab/Project/20", "my-org/proj-b", "proj-b");

            ClientGraphQlResponse projectsResp = mockProjectsPageWithGroup(List.of(proj1, proj2), LAST_PAGE);

            HttpGraphQlClient client = mockClient();
            mockSequentialExecute(client, projectsResp);
            when(groupProcessor.processId(any(), anyLong())).thenReturn(org.getId());
            when(graphQlClientProvider.getRateLimitRemaining(1L)).thenReturn(100);

            Repository repo2 = createTestRepository(20L);
            when(projectProcessor.processGraphQlResponse(eq(proj1), any(), anyLong(), any()))
                    .thenThrow(new RuntimeException("DB error"));
            when(projectProcessor.processGraphQlResponse(eq(proj2), any(), anyLong(), any()))
                    .thenReturn(new Result(true, repo2));

            GitLabSyncResult result = service.syncGroupProjects(1L, "my-org", "https://gitlab.com");

            assertThat(result.status()).isEqualTo(GitLabSyncResult.Status.COMPLETED_WITH_ERRORS);
            assertThat(result.synced()).hasSize(1);
            assertThat(result.synced().get(0).getId()).isEqualTo(20L);
            assertThat(result.projectsSkipped()).isEqualTo(1);
        }

        @Test
        void nullNodes_countedAsRedacted_producesErrors() {
            var proj1 = createMinimalProject("gid://gitlab/Project/10", "my-org/proj-a", "proj-a");

            // Simulate GitLab returning [proj1, null, null] — 2 null nodes due to access restrictions
            List<GitLabProjectResponse> nodesWithNulls = new ArrayList<>();
            nodesWithNulls.add(proj1);
            nodesWithNulls.add(null);
            nodesWithNulls.add(null);

            ClientGraphQlResponse projectsResp = mockProjectsPageWithGroup(nodesWithNulls, LAST_PAGE);

            HttpGraphQlClient client = mockClient();
            mockSequentialExecute(client, projectsResp);
            when(groupProcessor.processId(any(), anyLong())).thenReturn(org.getId());
            when(graphQlClientProvider.getRateLimitRemaining(1L)).thenReturn(100);

            Repository repo1 = createTestRepository(10L);
            when(projectProcessor.processGraphQlResponse(eq(proj1), any(), anyLong(), any()))
                    .thenReturn(new Result(true, repo1));

            GitLabSyncResult result = service.syncGroupProjects(1L, "my-org", "https://gitlab.com");

            // Redacted nodes indicate data loss and should produce COMPLETED_WITH_ERRORS
            assertThat(result.status()).isEqualTo(GitLabSyncResult.Status.COMPLETED_WITH_ERRORS);
            assertThat(result.synced()).hasSize(1);
            assertThat(result.projectsSkipped()).isZero();
            assertThat(result.projectsRedacted()).isEqualTo(2);
        }

        @Test
        void subgroupProject_usesOwnGroup() {
            var subGroupResponse = new GitLabGroupResponse(
                    "gid://gitlab/Group/99",
                    "my-org/sub-team",
                    "Sub Team",
                    null,
                    "https://gitlab.com/my-org/sub-team",
                    null,
                    "public",
                    null);

            // Project has its own group (from subgroup)
            var proj1 = new GitLabProjectResponse(
                    "gid://gitlab/Project/10",
                    "my-org/sub-team/proj-a",
                    "proj-a",
                    "https://gitlab.com/my-org/sub-team/proj-a",
                    null,
                    "public",
                    false,
                    null,
                    null,
                    subGroupResponse, // subgroup
                    null);

            ClientGraphQlResponse projectsResp = mockProjectsPageWithGroup(List.of(proj1), LAST_PAGE);

            HttpGraphQlClient client = mockClient();
            mockSequentialExecute(client, projectsResp, mockProjectsPage(List.of(), LAST_PAGE));

            Organization subOrg = new Organization();
            subOrg.setId(99L);
            subOrg.setLogin("my-org/sub-team");

            // First call: top-level group; subsequent calls: subgroup
            when(groupProcessor.processId(eq(DEFAULT_GROUP), anyLong())).thenReturn(org.getId());
            when(groupProcessor.processId(eq(subGroupResponse), anyLong())).thenReturn(subOrg.getId());
            when(graphQlClientProvider.getRateLimitRemaining(1L)).thenReturn(100);

            Repository repo1 = createTestRepository(10L);
            when(projectProcessor.processGraphQlResponse(eq(proj1), eq(subOrg.getId()), anyLong(), any()))
                    .thenReturn(new Result(true, repo1));

            GitLabSyncResult result = service.syncGroupProjects(1L, "my-org", "https://gitlab.com");

            assertThat(result.status()).isEqualTo(GitLabSyncResult.Status.COMPLETED);
            assertThat(result.synced()).hasSize(1);
            // Verify processor was called with the subgroup org, not the top-level org
            verify(projectProcessor).processGraphQlResponse(eq(proj1), eq(subOrg.getId()), anyLong(), any());
        }

        @Test
        void invalidFirstPage_returnsEmptyList() {
            HttpGraphQlClient client = mockClient();
            ClientGraphQlResponse invalidResp = mock(ClientGraphQlResponse.class);
            lenient().when(invalidResp.isValid()).thenReturn(false);
            lenient().when(invalidResp.getErrors()).thenReturn(List.of());

            // Invalid response → handler returns ABORT
            when(responseHandler.handle(eq(invalidResp), anyString(), any()))
                    .thenReturn(new HandleResult(HandleResult.Action.ABORT, null));

            GraphQlClient.RequestSpec requestSpec = mock(GraphQlClient.RequestSpec.class);
            when(client.documentName(anyString())).thenReturn(requestSpec);
            when(requestSpec.variable(anyString(), any())).thenReturn(requestSpec);
            when(requestSpec.execute()).thenReturn(Mono.just(invalidResp));

            when(graphQlClientProvider.getRateLimitRemaining(1L)).thenReturn(100);

            GitLabSyncResult result = service.syncGroupProjects(1L, "my-org", "https://gitlab.com");

            assertThat(result.synced()).isEmpty();
            assertThat(result.status()).isEqualTo(GitLabSyncResult.Status.ABORTED_ERROR);
        }

        @Test
        void reconciliation_recoversDroppedDirectProjects() {
            var projA = createMinimalProject("gid://gitlab/Project/10", "my-org/proj-a", "proj-a");
            var projB = createMinimalProject("gid://gitlab/Project/20", "my-org/proj-b", "proj-b");

            // Phase 1: includeSubgroups=true — returns only projA (bug drops projB)
            ClientGraphQlResponse mainPage = mockProjectsPageWithGroup(List.of(projA), LAST_PAGE);
            // Phase 2: includeSubgroups=false — returns both projA and projB
            ClientGraphQlResponse reconPage = mockProjectsPage(List.of(projA, projB), LAST_PAGE);

            HttpGraphQlClient client = mockClient();
            mockSequentialExecute(client, mainPage, reconPage);
            when(groupProcessor.processId(any(), anyLong())).thenReturn(org.getId());
            when(graphQlClientProvider.getRateLimitRemaining(1L)).thenReturn(100);

            Repository repoA = createTestRepository(10L);
            Repository repoB = createTestRepository(20L);
            var firstRead = new ReadersRead(1L, 31L, 10L, TEST_PROVIDER_ID, 3L, Instant.EPOCH);
            var secondRead = new ReadersRead(1L, 32L, 20L, TEST_PROVIDER_ID, 4L, Instant.EPOCH.plusSeconds(1));
            when(projectAdmission.beginRepositoryReads(originalConnection))
                    .thenReturn(
                            new RepositoryReads(1L, TEST_PROVIDER_ID, firstRead.requestedAt(), Map.of(10L, firstRead)),
                            new RepositoryReads(
                                    1L, TEST_PROVIDER_ID, secondRead.requestedAt(), Map.of(20L, secondRead)));
            when(projectProcessor.processGraphQlResponse(eq(projA), any(), anyLong(), any()))
                    .thenReturn(new Result(true, repoA));
            when(projectProcessor.processGraphQlResponse(eq(projB), any(), anyLong(), any()))
                    .thenReturn(new Result(true, repoB));

            GitLabSyncResult result = service.syncGroupProjects(1L, "my-org", "https://gitlab.com");

            assertThat(result.status()).isEqualTo(GitLabSyncResult.Status.COMPLETED);
            assertThat(result.synced()).hasSize(2);
            assertThat(result.synced()).extracting(Repository::getNativeId).containsExactlyInAnyOrder(10L, 20L);
            assertThat(result.projectsReconciled()).isEqualTo(1);
            var order = inOrder(projectAdmission, client, projectProcessor);
            order.verify(projectAdmission).beginRepositoryReads(originalConnection);
            order.verify(client).documentName("GetGroupProjects");
            order.verify(projectProcessor).processGraphQlResponse(eq(projA), any(), anyLong(), eq(firstRead));
            order.verify(projectAdmission).beginRepositoryReads(originalConnection);
            order.verify(client).documentName("GetGroupProjects");
            order.verify(projectProcessor).processGraphQlResponse(eq(projB), any(), anyLong(), eq(secondRead));
        }

        @Test
        void noReconciliationNeeded_whenAllProjectsPresent() {
            var projA = createMinimalProject("gid://gitlab/Project/10", "my-org/proj-a", "proj-a");
            var projB = createMinimalProject("gid://gitlab/Project/20", "my-org/proj-b", "proj-b");

            // Phase 1: returns both projects
            ClientGraphQlResponse mainPage = mockProjectsPageWithGroup(List.of(projA, projB), LAST_PAGE);
            // Phase 2: returns same projects (all duplicates, nothing to reconcile)
            ClientGraphQlResponse reconPage = mockProjectsPage(List.of(projA, projB), LAST_PAGE);

            HttpGraphQlClient client = mockClient();
            mockSequentialExecute(client, mainPage, reconPage);
            when(groupProcessor.processId(any(), anyLong())).thenReturn(org.getId());
            when(graphQlClientProvider.getRateLimitRemaining(1L)).thenReturn(100);

            Repository repoA = createTestRepository(10L);
            Repository repoB = createTestRepository(20L);
            when(projectProcessor.processGraphQlResponse(eq(projA), any(), anyLong(), any()))
                    .thenReturn(new Result(true, repoA));
            when(projectProcessor.processGraphQlResponse(eq(projB), any(), anyLong(), any()))
                    .thenReturn(new Result(true, repoB));

            GitLabSyncResult result = service.syncGroupProjects(1L, "my-org", "https://gitlab.com");

            assertThat(result.status()).isEqualTo(GitLabSyncResult.Status.COMPLETED);
            assertThat(result.synced()).hasSize(2);
            assertThat(result.projectsReconciled()).isZero();
        }

        @Test
        void subgroupSucceeds_reconciliationFails_preservesSubgroupResults() {
            var projA = createMinimalProject("gid://gitlab/Project/10", "my-org/proj-a", "proj-a");

            // Phase 1: succeeds
            ClientGraphQlResponse mainPage = mockProjectsPageWithGroup(List.of(projA), LAST_PAGE);
            // Phase 2: invalid response
            ClientGraphQlResponse reconPage = mock(ClientGraphQlResponse.class);
            lenient().when(reconPage.isValid()).thenReturn(false);
            lenient().when(reconPage.getErrors()).thenReturn(List.of());

            // Invalid reconciliation response → handler returns ABORT
            when(responseHandler.handle(eq(reconPage), anyString(), any()))
                    .thenReturn(new HandleResult(HandleResult.Action.ABORT, null));

            HttpGraphQlClient client = mockClient();
            mockSequentialExecute(client, mainPage, reconPage);
            when(groupProcessor.processId(any(), anyLong())).thenReturn(org.getId());
            when(graphQlClientProvider.getRateLimitRemaining(1L)).thenReturn(100);

            Repository repoA = createTestRepository(10L);
            when(projectProcessor.processGraphQlResponse(eq(projA), any(), anyLong(), any()))
                    .thenReturn(new Result(true, repoA));

            GitLabSyncResult result = service.syncGroupProjects(1L, "my-org", "https://gitlab.com");

            // Primary results preserved, but direct projects were never proven listed
            assertThat(result.status()).isEqualTo(GitLabSyncResult.Status.COMPLETED_WITH_ERRORS);
            assertThat(result.synced()).hasSize(1);
            assertThat(result.projectsReconciled()).isZero();
        }

        @Test
        void reconciliationWaitsForRateLimit_thenProceeds() throws InterruptedException {
            var projA = createMinimalProject("gid://gitlab/Project/10", "my-org/proj-a", "proj-a");
            var projB = createMinimalProject("gid://gitlab/Project/20", "my-org/proj-b", "proj-b");

            // Phase 1: returns only projA (bug drops projB)
            ClientGraphQlResponse mainPage = mockProjectsPageWithGroup(List.of(projA), LAST_PAGE);
            // Phase 2: reconciliation finds projB after rate limit wait
            ClientGraphQlResponse reconPage = mockProjectsPage(List.of(projA, projB), LAST_PAGE);

            HttpGraphQlClient client = mockClient();
            mockSequentialExecute(client, mainPage, reconPage);
            when(groupProcessor.processId(any(), anyLong())).thenReturn(org.getId());
            when(graphQlClientProvider.getRateLimitRemaining(1L)).thenReturn(100);

            Repository repoA = createTestRepository(10L);
            Repository repoB = createTestRepository(20L);
            when(projectProcessor.processGraphQlResponse(eq(projA), any(), anyLong(), any()))
                    .thenReturn(new Result(true, repoA));
            when(projectProcessor.processGraphQlResponse(eq(projB), any(), anyLong(), any()))
                    .thenReturn(new Result(true, repoB));

            GitLabSyncResult result = service.syncGroupProjects(1L, "my-org", "https://gitlab.com");

            assertThat(result.status()).isEqualTo(GitLabSyncResult.Status.COMPLETED);
            assertThat(result.synced()).hasSize(2);
            assertThat(result.projectsReconciled()).isEqualTo(1);
            // Verify canonical rate limit pattern: waitIfRateLimitLow called during reconciliation
            verify(graphQlClientProvider, atLeast(1)).waitIfRateLimitLow(1L);
        }

        @Test
        void allProjectsOnlyInDirect_extremeBugManifestation() {
            var projA = createMinimalProject("gid://gitlab/Project/10", "my-org/proj-a", "proj-a");
            var projB = createMinimalProject("gid://gitlab/Project/20", "my-org/proj-b", "proj-b");

            // Phase 1: includeSubgroups=true returns empty (extreme bug)
            ClientGraphQlResponse mainPage = mockProjectsPageWithGroup(List.of(), LAST_PAGE);
            // Phase 2: includeSubgroups=false returns all direct projects
            ClientGraphQlResponse reconPage = mockProjectsPage(List.of(projA, projB), LAST_PAGE);

            HttpGraphQlClient client = mockClient();
            mockSequentialExecute(client, mainPage, reconPage);
            when(groupProcessor.processId(any(), anyLong())).thenReturn(org.getId());
            when(graphQlClientProvider.getRateLimitRemaining(1L)).thenReturn(100);

            Repository repoA = createTestRepository(10L);
            Repository repoB = createTestRepository(20L);
            when(projectProcessor.processGraphQlResponse(eq(projA), any(), anyLong(), any()))
                    .thenReturn(new Result(true, repoA));
            when(projectProcessor.processGraphQlResponse(eq(projB), any(), anyLong(), any()))
                    .thenReturn(new Result(true, repoB));

            GitLabSyncResult result = service.syncGroupProjects(1L, "my-org", "https://gitlab.com");

            assertThat(result.status()).isEqualTo(GitLabSyncResult.Status.COMPLETED);
            assertThat(result.synced()).hasSize(2);
            assertThat(result.projectsReconciled()).isEqualTo(2);
        }

        @Test
        void fewerProjectsThanReportedCount_isIncomplete() {
            var projA = createMinimalProject("gid://gitlab/Project/10", "my-org/proj-a", "proj-a");
            ClientGraphQlResponse page = mockProjectsPageWithGroup(List.of(projA), LAST_PAGE);
            reportCount(page, 2);

            HttpGraphQlClient client = mockClient();
            mockSequentialExecute(client, page);
            when(groupProcessor.processId(any(), anyLong())).thenReturn(org.getId());
            when(graphQlClientProvider.getRateLimitRemaining(1L)).thenReturn(100);
            when(projectProcessor.processGraphQlResponse(eq(projA), any(), anyLong(), any()))
                    .thenReturn(new Result(true, createTestRepository(10L)));

            GitLabSyncResult result = service.syncGroupProjects(1L, "my-org", "https://gitlab.com");

            assertThat(result.status()).isEqualTo(GitLabSyncResult.Status.COMPLETED_WITH_ERRORS);
            assertThat(result.synced()).extracting(Repository::getNativeId).containsExactly(10L);
        }

        @Test
        void missingPageInfo_isIncomplete() {
            var projA = createMinimalProject("gid://gitlab/Project/10", "my-org/proj-a", "proj-a");
            ClientGraphQlResponse page = mockProjectsPageWithGroup(List.of(projA), null);

            HttpGraphQlClient client = mockClient();
            mockSequentialExecute(client, page);
            when(groupProcessor.processId(any(), anyLong())).thenReturn(org.getId());
            when(graphQlClientProvider.getRateLimitRemaining(1L)).thenReturn(100);
            when(projectProcessor.processGraphQlResponse(eq(projA), any(), anyLong(), any()))
                    .thenReturn(new Result(true, createTestRepository(10L)));

            GitLabSyncResult result = service.syncGroupProjects(1L, "my-org", "https://gitlab.com");

            assertThat(result.status()).isEqualTo(GitLabSyncResult.Status.ABORTED_ERROR);
            assertThat(result.synced()).extracting(Repository::getNativeId).containsExactly(10L);
        }

        @Test
        void nextPageWithoutCursor_isIncomplete() {
            var projA = createMinimalProject("gid://gitlab/Project/10", "my-org/proj-a", "proj-a");
            ClientGraphQlResponse page = mockProjectsPageWithGroup(List.of(projA), new GitLabPageInfo(true, null));

            HttpGraphQlClient client = mockClient();
            mockSequentialExecute(client, page);
            when(groupProcessor.processId(any(), anyLong())).thenReturn(org.getId());
            when(graphQlClientProvider.getRateLimitRemaining(1L)).thenReturn(100);
            when(projectProcessor.processGraphQlResponse(eq(projA), any(), anyLong(), any()))
                    .thenReturn(new Result(true, createTestRepository(10L)));

            GitLabSyncResult result = service.syncGroupProjects(1L, "my-org", "https://gitlab.com");

            assertThat(result.status()).isEqualTo(GitLabSyncResult.Status.ABORTED_ERROR);
            assertThat(result.synced()).extracting(Repository::getNativeId).containsExactly(10L);
        }

        @Test
        void reportedCountMetAfterReconciliation_isComplete() {
            var projA = createMinimalProject("gid://gitlab/Project/10", "my-org/proj-a", "proj-a");
            var projB = createMinimalProject("gid://gitlab/Project/20", "my-org/proj-b", "proj-b");
            ClientGraphQlResponse mainPage = mockProjectsPageWithGroup(List.of(projA), LAST_PAGE);
            reportCount(mainPage, 2);
            ClientGraphQlResponse reconPage = mockProjectsPage(List.of(projA, projB), LAST_PAGE);

            HttpGraphQlClient client = mockClient();
            mockSequentialExecute(client, mainPage, reconPage);
            when(groupProcessor.processId(any(), anyLong())).thenReturn(org.getId());
            when(graphQlClientProvider.getRateLimitRemaining(1L)).thenReturn(100);
            when(projectProcessor.processGraphQlResponse(eq(projA), any(), anyLong(), any()))
                    .thenReturn(new Result(true, createTestRepository(10L)));
            when(projectProcessor.processGraphQlResponse(eq(projB), any(), anyLong(), any()))
                    .thenReturn(new Result(true, createTestRepository(20L)));

            GitLabSyncResult result = service.syncGroupProjects(1L, "my-org", "https://gitlab.com");

            assertThat(result.status()).isEqualTo(GitLabSyncResult.Status.COMPLETED);
            assertThat(result.synced()).extracting(Repository::getNativeId).containsExactly(10L, 20L);
        }

        @Test
        void directProjectsWithoutPageInfo_isIncompleteEvenWhenReportedCountIsMet() {
            assertIncompleteWhenDirectProjectsEndWith(null);
        }

        @Test
        void directProjectsNextPageWithoutCursor_isIncompleteEvenWhenReportedCountIsMet() {
            assertIncompleteWhenDirectProjectsEndWith(new GitLabPageInfo(true, null));
        }

        /** The primary listing is explicit and its count is met; only the direct-project pass ends ambiguously. */
        private void assertIncompleteWhenDirectProjectsEndWith(@Nullable GitLabPageInfo directPageInfo) {
            var projA = createMinimalProject("gid://gitlab/Project/10", "my-org/proj-a", "proj-a");
            ClientGraphQlResponse mainPage = mockProjectsPageWithGroup(List.of(projA), LAST_PAGE);
            reportCount(mainPage, 1);
            ClientGraphQlResponse reconPage = mockProjectsPage(List.of(projA), directPageInfo);

            HttpGraphQlClient client = mockClient();
            mockSequentialExecute(client, mainPage, reconPage);
            when(groupProcessor.processId(any(), anyLong())).thenReturn(org.getId());
            when(graphQlClientProvider.getRateLimitRemaining(1L)).thenReturn(100);
            when(projectProcessor.processGraphQlResponse(eq(projA), any(), anyLong(), any()))
                    .thenReturn(new Result(true, createTestRepository(10L)));

            GitLabSyncResult result = service.syncGroupProjects(1L, "my-org", "https://gitlab.com");

            assertThat(result.status()).isEqualTo(GitLabSyncResult.Status.COMPLETED_WITH_ERRORS);
            assertThat(result.synced()).extracting(Repository::getNativeId).containsExactly(10L);
        }

        @Test
        void reconciliationSkipped_whenPrimarySyncHadApiFailure() {
            HttpGraphQlClient client = mockClient();
            ClientGraphQlResponse invalidResp = mock(ClientGraphQlResponse.class);
            lenient().when(invalidResp.isValid()).thenReturn(false);
            lenient().when(invalidResp.getErrors()).thenReturn(List.of());

            // Invalid response → handler returns ABORT
            when(responseHandler.handle(eq(invalidResp), anyString(), any()))
                    .thenReturn(new HandleResult(HandleResult.Action.ABORT, null));

            GraphQlClient.RequestSpec requestSpec = mock(GraphQlClient.RequestSpec.class);
            when(client.documentName(anyString())).thenReturn(requestSpec);
            when(requestSpec.variable(anyString(), any())).thenReturn(requestSpec);
            when(requestSpec.execute()).thenReturn(Mono.just(invalidResp));

            when(graphQlClientProvider.getRateLimitRemaining(1L)).thenReturn(100);

            GitLabSyncResult result = service.syncGroupProjects(1L, "my-org", "https://gitlab.com");

            // API failure → hadApiFailure=true → reconciliation not attempted
            assertThat(result.status()).isEqualTo(GitLabSyncResult.Status.ABORTED_ERROR);
            assertThat(result.synced()).isEmpty();
            assertThat(result.projectsReconciled()).isZero();
        }

        private static Repository createTestRepository(long nativeId) {
            Repository repo = new Repository();
            repo.setId(nativeId);
            repo.setNativeId(nativeId);
            return repo;
        }

        private static final GitLabPageInfo LAST_PAGE = new GitLabPageInfo(false, null);

        private static final GitLabGroupResponse DEFAULT_GROUP = new GitLabGroupResponse(
                "gid://gitlab/Group/1", "my-org", "My Org", null, "https://gitlab.com/my-org", null, "public", null);

        private GitLabProjectResponse createMinimalProject(String gid, String fullPath, String name) {
            return new GitLabProjectResponse(
                    gid,
                    fullPath,
                    name,
                    "https://gitlab.com/" + fullPath,
                    null,
                    "public",
                    false,
                    null,
                    null,
                    null,
                    null);
        }

        /**
         * Mocks a projects page response that also includes inline group data
         * (used for first page where group is extracted).
         */
        @SuppressWarnings("unchecked")
        private ClientGraphQlResponse mockProjectsPageWithGroup(
                List<GitLabProjectResponse> projects, @Nullable GitLabPageInfo pageInfo) {
            ClientGraphQlResponse resp = mockProjectsPage(projects, pageInfo);

            // Add group field (inlined in GetGroupProjects query)
            ClientResponseField groupField = mock(ClientResponseField.class);
            lenient().when(groupField.toEntity(GitLabGroupResponse.class)).thenReturn(DEFAULT_GROUP);
            lenient().when(resp.field("group")).thenReturn(groupField);

            return resp;
        }

        @SuppressWarnings("unchecked")
        private ClientGraphQlResponse mockProjectsPage(
                List<GitLabProjectResponse> projects, @Nullable GitLabPageInfo pageInfo) {
            for (GitLabProjectResponse project : projects) {
                if (project != null) {
                    GitLabAdmissionTestFixtures.discovery(
                            projectAdmission,
                            originalConnection,
                            Long.parseLong(project.id().substring(project.id().lastIndexOf('/') + 1)),
                            Objects.requireNonNull(project.fullPath()),
                            "https://gitlab.com");
                }
            }
            ClientGraphQlResponse resp = mock(ClientGraphQlResponse.class);
            lenient().when(resp.isValid()).thenReturn(true);
            answerFor(resp, "gid://gitlab/Group/1");

            ClientResponseField nodesField = mock(ClientResponseField.class);
            lenient()
                    .when(nodesField.<GitLabProjectResponse>toEntityList(any(Class.class)))
                    .thenReturn(projects);
            lenient().when(resp.field("group.projects.nodes")).thenReturn(nodesField);

            ClientResponseField pageInfoField = mock(ClientResponseField.class);
            lenient()
                    .when(pageInfoField.<GitLabPageInfo>toEntity(any(Class.class)))
                    .thenReturn(pageInfo);
            lenient().when(resp.field("group.projects.pageInfo")).thenReturn(pageInfoField);

            return resp;
        }

        private void answerFor(ClientGraphQlResponse response, @Nullable String groupId) {
            ClientResponseField idField = mock(ClientResponseField.class);
            lenient().when(idField.<String>getValue()).thenReturn(groupId);
            lenient().when(response.field("group.id")).thenReturn(idField);
        }

        /** GitLab's {@code group.projects.count} for the listing on this page. */
        private void reportCount(ClientGraphQlResponse response, int count) {
            ClientResponseField countField = mock(ClientResponseField.class);
            when(countField.<Integer>getValue()).thenReturn(count);
            when(response.field("group.projects.count")).thenReturn(countField);
        }

        private void mockSequentialExecute(
                HttpGraphQlClient client, ClientGraphQlResponse first, ClientGraphQlResponse... rest) {
            GraphQlClient.RequestSpec requestSpec = mock(GraphQlClient.RequestSpec.class);
            when(client.documentName(anyString())).thenReturn(requestSpec);
            when(requestSpec.variable(anyString(), any())).thenReturn(requestSpec);

            var responses = when(requestSpec.execute()).thenReturn(Mono.just(first));

            for (ClientGraphQlResponse response : rest) {

                responses = responses.thenReturn(Mono.just(response));
            }
        }
    }

    private HttpGraphQlClient mockClient() {
        HttpGraphQlClient client = mock(HttpGraphQlClient.class);
        when(graphQlClientProvider.forScope(any(), any())).thenReturn(client);
        return client;
    }
}
