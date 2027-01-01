package de.tum.cit.aet.hephaestus.context.sync.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionDetailDTO;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProgressDTO;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.IntegrationCatalogEntryDTO;
import de.tum.cit.aet.hephaestus.context.connections.connection.IntegrationNextAction;
import de.tum.cit.aet.hephaestus.context.connections.connection.IntegrationNoActionReason;
import de.tum.cit.aet.hephaestus.context.connections.integrations.IntegrationSync;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ConnectionSyncDetails;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ConnectionSyncStateProvider;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResourceState;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.sync.SyncJob;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobRepository;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobStatus;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * Controller-level coverage for the unified sync surface: status for a connected + a non-ACTIVE
 * connection (must NOT 404), the manual-trigger idempotent-absorb ("Sync now" then a duplicate),
 * cancel, the catalog endpoint, and the class-level {@code @RequireAtLeastWorkspaceAdmin} gate.
 *
 * <p>The test worker runs on the request thread. Scenarios that need to
 * observe a job while still RUNNING therefore fire the request on a background thread and use the
 * mock runner's cooperative-cancellation answer (or a start/release latch pair) to control timing.
 */
@Import(SyncControllerTestConfiguration.class)
class SyncControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private SyncControllerTestConfiguration.SyncControllerTestDriver syncDriver;

    private ConnectionSyncStateProvider githubSyncStateProvider;
    private IntegrationSync<?, ?> githubSyncRunner;

    @Autowired
    private SyncJobRepository syncJobRepository;

    private Workspace workspace;
    private Connection connection;

    /** A second tenant the test's admin has NO membership in — the cross-tenant IDOR target. */
    private Workspace otherWorkspace;

    private Connection otherConnection;
    private SyncJob otherJob;

    @BeforeEach
    void setUp() {
        githubSyncStateProvider = syncDriver.stateProvider();
        githubSyncRunner = syncDriver.runner();
        reset(githubSyncStateProvider, githubSyncRunner);
        when(githubSyncStateProvider.kind()).thenReturn(IntegrationKind.GITHUB);
        when(githubSyncStateProvider.describe(any(), anyLong())).thenReturn(ConnectionSyncDetails.empty());
        when(githubSyncStateProvider.resources(any(), anyLong())).thenReturn(List.of());
        doNothing().when(githubSyncRunner).sync(any());

        ProviderUser owner = persistUser("sync-owner-" + System.nanoTime());
        workspace = createWorkspace(
                "sync-ws-" + System.nanoTime(), "Sync Observability Test", "sync-org", AccountType.ORG, owner);
        connection = connectionRepository.save(
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(100L, null)));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection = connectionRepository.save(connection);

        // A second tenant, owned by a different user. The @WithAdminUser principal is made an ADMIN
        // of
        // `workspace` only (via ensureAdminMembership) and never of this one, so every request it
        // makes
        // against these ids is a genuine cross-tenant reach.
        ProviderUser otherOwner = persistUser("sync-other-owner-" + System.nanoTime());
        otherWorkspace = createWorkspace(
                "sync-other-ws-" + System.nanoTime(), "Other Tenant", "other-org", AccountType.ORG, otherOwner);
        otherConnection = connectionRepository.save(
                new Connection(otherWorkspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(200L, null)));
        ConnectionFixtures.reachState(otherConnection, ConnectionState.ACTIVE);
        otherConnection = connectionRepository.save(otherConnection);
        otherJob = new SyncJob(
                otherWorkspace.getId(),
                otherConnection.getId(),
                IntegrationKind.GITHUB,
                SyncJobType.RECONCILIATION,
                SyncJobTrigger.MANUAL,
                null);
        // Keep this other tenant's job out of the waiting queue that the test worker drains.
        otherJob.setStatus(SyncJobStatus.RUNNING);
        otherJob = syncJobRepository.save(otherJob);
    }

    @Test
    @WithAdminUser
    void status_connectedActiveConnection_returns200Healthy() {
        ensureAdminMembership(workspace);

        ConnectionSyncStatusDTO status = statusRequest()
                .expectStatus()
                .isOk()
                .expectBody(ConnectionSyncStatusDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(status).isNotNull();
        assertThat(status.connectionId()).isEqualTo(connection.getId());
        assertThat(status.connectionState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(status.health()).isEqualTo(ConnectionHealth.HEALTHY);
        assertThat(status.activeJob()).isNull();
    }

    @Test
    @WithAdminUser
    @DisplayName("a disconnected connection still answers 200 with a state-aware DTO, never 404")
    void status_disconnectedConnection_returns200WithItsHealth() {
        ensureAdminMembership(workspace);
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        connectionRepository.save(connection);

        ConnectionSyncStatusDTO status = statusRequest()
                .expectStatus()
                .isOk()
                .expectBody(ConnectionSyncStatusDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(status).isNotNull();
        assertThat(status.health()).isEqualTo(ConnectionHealth.DISCONNECTED);
    }

    @Test
    @WithAdminUser
    void status_unknownConnectionId_returns404() {
        ensureAdminMembership(workspace);

        webTestClient
                .get()
                .uri(
                        "/workspaces/{slug}/connections/{id}/sync",
                        workspace.getWorkspaceSlug(),
                        connection.getId() + 999_999)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void trigger_thenDuplicateWhileRunning_isIdempotentAbsorb() throws InterruptedException {
        ensureAdminMembership(workspace);
        // Captured on the TEST thread: @WithAdminUser's SecurityContext lives in a plain
        // (non-inheritable)
        // ThreadLocal, so a background Thread sees no authentication unless the token travels
        // explicitly.
        String adminToken = TestAuthUtils.getCurrentUserToken();
        CountDownLatch runnerStarted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(invocation -> {
                    runnerStarted.countDown();
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return null;
                })
                .when(githubSyncRunner)
                .sync(any());

        AtomicReference<WebTestClient.ResponseSpec> firstResponse = new AtomicReference<>();
        Thread firstCaller = new Thread(() -> firstResponse.set(triggerRequest(adminToken)));
        firstCaller.start();

        assertThat(runnerStarted.await(5, TimeUnit.SECONDS)).isTrue();

        // Duplicate manual trigger while the first job is still RUNNING: idempotent-absorb, 200 not
        // 409.
        SyncJobDTO duplicateJob = triggerRequest(adminToken)
                .expectStatus()
                .isOk()
                .expectBody(SyncJobDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(duplicateJob).isNotNull();

        release.countDown();
        firstCaller.join(5000);

        WebTestClient.ResponseSpec response = firstResponse.get();
        assertNotNull(response);
        SyncJobDTO firstJob = response.expectStatus()
                .isEqualTo(HttpStatus.ACCEPTED)
                .expectBody(SyncJobDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(firstJob).isNotNull();
        assertThat(duplicateJob.id()).isEqualTo(firstJob.id());
    }

    @Test
    @WithAdminUser
    @DisplayName(
            "a BACKFILL requested while a RECONCILIATION is running is a type conflict → 409, not a" + " 200-absorb")
    void trigger_backfillWhileReconciliationRunning_returns409NotAbsorb() throws InterruptedException {
        ensureAdminMembership(workspace);
        when(githubSyncRunner.supportsBackfill()).thenReturn(true);
        String adminToken = TestAuthUtils.getCurrentUserToken();
        CountDownLatch runnerStarted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(invocation -> {
                    runnerStarted.countDown();
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return null;
                })
                .when(githubSyncRunner)
                .sync(any());

        AtomicReference<WebTestClient.ResponseSpec> firstResponse = new AtomicReference<>();
        Thread firstCaller = new Thread(() -> firstResponse.set(triggerRequest(adminToken))); // RECONCILIATION
        firstCaller.start();
        assertThat(runnerStarted.await(5, TimeUnit.SECONDS)).isTrue();

        // Different-type request while the reconciliation holds the one-active slot: genuine
        // conflict, not absorb.
        triggerRequest(adminToken, SyncJobType.BACKFILL)
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody(Void.class);

        release.countDown();
        firstCaller.join(5000);
    }

    @Test
    @WithAdminUser
    @DisplayName("an empty body (missing sync type) is a 400, not a misleading 409 from the NOT-NULL" + " column")
    void trigger_missingType_returns400() {
        ensureAdminMembership(workspace);
        webTestClient
                .post()
                .uri("/workspaces/{slug}/connections/{id}/sync/jobs", workspace.getWorkspaceSlug(), connection.getId())
                .headers(h -> h.setBearerAuth(TestAuthUtils.getCurrentUserToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{}")
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.errors.type[0]")
                .exists();
    }

    @Test
    @WithAdminUser
    void trigger_initialBelongsToActivationAndRemainsAConflict() {
        ensureAdminMembership(workspace);
        webTestClient
                .post()
                .uri("/workspaces/{slug}/connections/{id}/sync/jobs", workspace.getWorkspaceSlug(), connection.getId())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"type\":\"INITIAL\"}")
                .exchange()
                .expectStatus()
                .isEqualTo(409);
    }

    @Test
    @WithAdminUser
    void trigger_notActiveConnection_returns409() {
        ensureAdminMembership(workspace);
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        connectionRepository.save(connection);

        triggerRequest(TestAuthUtils.getCurrentUserToken())
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void cancel_runningJob_stopsItCooperatively() throws InterruptedException {
        ensureAdminMembership(workspace);
        String adminToken = TestAuthUtils.getCurrentUserToken();
        CountDownLatch runnerStarted = new CountDownLatch(1);
        doAnswer(invocation -> {
                    runnerStarted.countDown();
                    var handle = invocation.<SyncRun<?, ?>>getArgument(0).handle();
                    long deadline = System.currentTimeMillis() + 5000;
                    while (!handle.isCancellationRequested() && System.currentTimeMillis() < deadline) {
                        try {
                            Thread.sleep(25); // NOPMD - poll interval of a bounded wait
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return null;
                        }
                    }
                    // A real cooperative runner reports that it stopped early so the engine
                    // finalizes CANCELLED;
                    // a body that merely returns after seeing the flag is (correctly)
                    // recorded SUCCEEDED.
                    if (handle.isCancellationRequested()) {
                        handle.reportCancelled();
                    }
                    return null;
                })
                .when(githubSyncRunner)
                .sync(any());

        AtomicReference<WebTestClient.ResponseSpec> firstResponse = new AtomicReference<>();
        Thread firstCaller = new Thread(() -> firstResponse.set(triggerRequest(adminToken)));
        firstCaller.start();
        assertThat(runnerStarted.await(5, TimeUnit.SECONDS)).isTrue();

        SyncJobDTO created = duplicateJobDuringRun(adminToken);

        webTestClient
                .patch()
                .uri(
                        "/workspaces/{slug}/connections/{id}/sync/jobs/{jobId}",
                        workspace.getWorkspaceSlug(),
                        connection.getId(),
                        created.id())
                .headers(h -> h.setBearerAuth(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"cancelRequested\":true}")
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.ACCEPTED)
                .expectBody(Void.class);

        firstCaller.join(5000);

        ConnectionSyncStatusDTO status = statusRequest()
                .expectStatus()
                .isOk()
                .expectBody(ConnectionSyncStatusDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(status).isNotNull();
        assertThat(status.activeJob()).isNull();
        assertThat(status.lastJob()).isNotNull();
        assertThat(status.lastJob().status()).isEqualTo(SyncJobStatus.CANCELLED);

        webTestClient
                .patch()
                .uri(
                        "/workspaces/{slug}/connections/{id}/sync/jobs/{jobId}",
                        workspace.getWorkspaceSlug(),
                        connection.getId(),
                        created.id())
                .headers(h -> h.setBearerAuth(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"cancelRequested\":true}")
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody()
                .jsonPath("$.detail")
                .value(detail -> assertThat(String.valueOf(detail)).contains("CANCELLED"));
    }

    @Test
    @WithAdminUser
    void updateJob_withoutCancellationRequest_returns400() {
        ensureAdminMembership(workspace);

        webTestClient
                .patch()
                .uri(
                        "/workspaces/{slug}/connections/{id}/sync/jobs/{jobId}",
                        workspace.getWorkspaceSlug(),
                        connection.getId(),
                        1L)
                .headers(h -> h.setBearerAuth(TestAuthUtils.getCurrentUserToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"cancelRequested\":false}")
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.errors.cancelRequested[0]")
                .isEqualTo("cancelRequested must be true");
    }

    @Test
    @WithAdminUser
    void catalog_offersToSyncGithubAndSaysWhyOutlineCannotConnect() {
        ensureAdminMembership(workspace);

        List<IntegrationCatalogEntryDTO> catalog = webTestClient
                .get()
                .uri("/workspaces/{slug}/connections/catalog", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(IntegrationCatalogEntryDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(catalog).isNotNull();
        IntegrationCatalogEntryDTO github = catalog.stream()
                .filter(e -> IntegrationKind.GITHUB.equals(e.kind()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("GITHUB missing from catalog"));
        assertThat(github.nextAction()).isEqualTo(IntegrationNextAction.SYNC);
        assertThat(github.connectionId()).isEqualTo(connection.getId());
        assertThat(github.managedAtProvider()).isTrue();
        assertThat(github.credentialsStored()).isFalse();
        assertThat(catalog)
                .filteredOn(entry -> IntegrationKind.GITLAB.equals(entry.kind()))
                .singleElement()
                .satisfies(gitlab -> {
                    assertThat(gitlab.nextAction()).isEqualTo(IntegrationNextAction.CONNECT);
                    assertThat(gitlab.connectionId()).isNull();
                });
        // Outline is off unless the operator enables it, so this deployment cannot connect it.
        IntegrationCatalogEntryDTO outline = catalog.stream()
                .filter(e -> IntegrationKind.OUTLINE.equals(e.kind()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("OUTLINE missing from catalog"));
        assertThat(outline.noActionReason()).isEqualTo(IntegrationNoActionReason.NOT_ENABLED);
    }

    @Test
    @WithMentorUser
    @DisplayName("a workspace MEMBER is forbidden from every sync endpoint")
    void nonAdminMember_forbiddenEverywhere() {
        ProviderUser member = persistUser("mentor");
        ensureMembership(workspace, member, WorkspaceRole.MEMBER);

        statusRequest().expectStatus().isForbidden().expectBody(Void.class);
        webTestClient
                .get()
                .uri("/workspaces/{slug}/connections/catalog", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        triggerRequest(TestAuthUtils.getCurrentUserToken())
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    @DisplayName("an admin of workspace A cannot reach workspace B's connection through ANY sync" + " endpoint")
    void crossTenantConnection_everyEndpointReturns404() {
        ensureAdminMembership(workspace);
        String adminToken = TestAuthUtils.getCurrentUserToken();
        long foreignId = otherConnection.getId();

        // 404, never 403: distinguishing "no such connection" from "exists, but not yours" would
        // hand a
        // probing admin an existence oracle over other tenants' connection ids. And never 200 —
        // that is
        // the IDOR itself. Both wrong answers are asserted against by pinning the exact status.
        webTestClient
                .get()
                .uri("/workspaces/{slug}/connections/{id}/sync", workspace.getWorkspaceSlug(), foreignId)
                .headers(h -> h.setBearerAuth(adminToken))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        webTestClient
                .get()
                .uri("/workspaces/{slug}/connections/{id}/sync/resources", workspace.getWorkspaceSlug(), foreignId)
                .headers(h -> h.setBearerAuth(adminToken))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        webTestClient
                .get()
                .uri("/workspaces/{slug}/connections/{id}/sync/jobs", workspace.getWorkspaceSlug(), foreignId)
                .headers(h -> h.setBearerAuth(adminToken))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        webTestClient
                .post()
                .uri("/workspaces/{slug}/connections/{id}/sync/jobs", workspace.getWorkspaceSlug(), foreignId)
                .headers(h -> h.setBearerAuth(adminToken))
                .bodyValue(new TriggerSyncJobRequestDTO(SyncJobType.RECONCILIATION))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        webTestClient
                .patch()
                .uri(
                        "/workspaces/{slug}/connections/{id}/sync/jobs/{jobId}",
                        workspace.getWorkspaceSlug(),
                        foreignId,
                        otherJob.getId())
                .headers(h -> h.setBearerAuth(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"cancelRequested\":true}")
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        // The reach must not have mutated the other tenant's job on the way to the 404.
        assertThat(syncJobRepository.findById(otherJob.getId()).orElseThrow().isCancelRequested())
                .isFalse();
    }

    @Test
    @WithAdminUser
    @DisplayName("another tenant's job id, laundered through the admin's OWN connection, is still a 404")
    void crossTenantJobViaOwnConnection_returns404AndDoesNotCancel() {
        // Cancellation resolves jobs independently of connections, so it needs its own cross-workspace check.
        ensureAdminMembership(workspace);

        webTestClient
                .patch()
                .uri(
                        "/workspaces/{slug}/connections/{id}/sync/jobs/{jobId}",
                        workspace.getWorkspaceSlug(),
                        connection.getId(),
                        otherJob.getId())
                .headers(h -> h.setBearerAuth(TestAuthUtils.getCurrentUserToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"cancelRequested\":true}")
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        assertThat(syncJobRepository.findById(otherJob.getId()).orElseThrow().isCancelRequested())
                .isFalse();
    }

    @Test
    @WithAdminUser
    void shouldListTheSyncJobsOfTheConnectionNewestFirst() {
        ensureAdminMembership(workspace);
        Connection slack = connectionRepository.save(
                ConnectionFixtures.slack(workspace.getId(), new SlackConfig("T-sync-jobs", null, null)));
        syncJobRepository.save(new SyncJob(
                workspace.getId(),
                slack.getId(),
                IntegrationKind.SLACK,
                SyncJobType.INITIAL,
                SyncJobTrigger.LIFECYCLE,
                null));
        SyncJob failed = new SyncJob(
                workspace.getId(),
                connection.getId(),
                IntegrationKind.GITHUB,
                SyncJobType.INITIAL,
                SyncJobTrigger.LIFECYCLE,
                null);
        failed.setStatus(SyncJobStatus.FAILED);
        failed.setErrorSummary("GitHub did not answer");
        failed = syncJobRepository.save(failed);
        SyncJob running = new SyncJob(
                workspace.getId(),
                connection.getId(),
                IntegrationKind.GITHUB,
                SyncJobType.RECONCILIATION,
                SyncJobTrigger.SCHEDULED,
                null);
        running.setStatus(SyncJobStatus.RUNNING);
        running.setItemsProcessed(3);
        running = syncJobRepository.save(running);

        OffsetPageDTO<SyncJobDTO> newest = jobs(0);
        OffsetPageDTO<SyncJobDTO> oldest = jobs(1);

        assertThat(newest.totalElements()).isEqualTo(2);
        assertThat(newest.totalPages()).isEqualTo(2);
        SyncJobDTO first = newest.content().getFirst();
        assertThat(first.id()).isEqualTo(running.getId());
        assertThat(first.type()).isEqualTo(SyncJobType.RECONCILIATION);
        assertThat(first.trigger()).isEqualTo(SyncJobTrigger.SCHEDULED);
        assertThat(first.status()).isEqualTo(SyncJobStatus.RUNNING);
        assertThat(first.itemsProcessed()).isEqualTo(3);
        assertThat(oldest.page()).isEqualTo(1);
        SyncJobDTO second = oldest.content().getFirst();
        assertThat(second.id()).isEqualTo(failed.getId());
        assertThat(second.status()).isEqualTo(SyncJobStatus.FAILED);
        assertThat(second.errorSummary()).isEqualTo("GitHub did not answer");
    }

    @Test
    @WithAdminUser
    void shouldReadTheProgressOfEachConnectionWithTheList() {
        ensureAdminMembership(workspace);
        Connection second = new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(101L, null));
        ConnectionFixtures.reachState(second, ConnectionState.ACTIVE);
        second = connectionRepository.save(second);
        long secondId = second.getId();
        var older = Instant.parse("2026-05-01T10:00:00Z");
        var newer = Instant.parse("2026-05-02T10:00:00Z");
        finished(connection, SyncJobStatus.SUCCEEDED, older);
        finished(connection, SyncJobStatus.SUCCEEDED_WITH_WARNINGS, newer);
        finished(connection, SyncJobStatus.FAILED, newer.plusSeconds(60));
        SyncJob running = new SyncJob(
                workspace.getId(),
                secondId,
                IntegrationKind.GITHUB,
                SyncJobType.INITIAL,
                SyncJobTrigger.LIFECYCLE,
                null);
        running.setStatus(SyncJobStatus.RUNNING);
        running.setItemsProcessed(3);
        running = syncJobRepository.save(running);
        when(githubSyncStateProvider.resources(any(), eq(connection.getId())))
                .thenReturn(List.of(place(1, newer, null), place(2, null, "GitHub did not answer")));

        var listed = required(webTestClient
                .get()
                .uri("/workspaces/{slug}/connections", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(ConnectionDetailDTO.class)
                .returnResult()
                .getResponseBody());

        var first = progressOf(listed, connection.getId());
        assertThat(first.lastSuccessfulSyncAt()).isEqualTo(newer);
        assertThat(first.included()).isEqualTo(new ConnectionProgressDTO.IncludedProgressDTO(2L, 1L, 1L, 0L));
        assertThat(first.activeJob()).isNull();
        var other = progressOf(listed, secondId);
        assertThat(other.lastSuccessfulSyncAt()).isNull();
        assertThat(other.included().total()).isZero();
        var job = required(other.activeJob());
        assertThat(job.id()).isEqualTo(running.getId());
        assertThat(job.status()).isEqualTo(ConnectionProgressDTO.ActiveSyncDTO.Status.RUNNING);
        assertThat(job.itemsProcessed()).isEqualTo(3);
    }

    private static ConnectionProgressDTO progressOf(List<ConnectionDetailDTO> listed, long connectionId) {
        return required(listed.stream()
                .filter(entry -> Objects.equals(entry.id(), connectionId))
                .findFirst()
                .orElseThrow()
                .progress());
    }

    private static SyncResourceState place(long id, @Nullable Instant syncedAt, @Nullable String error) {
        return new SyncResourceState(
                Long.toString(id),
                "acme/" + id,
                "acme/" + id,
                SyncResourceState.Type.REPOSITORY,
                SyncResourceState.STATE_SYNCED,
                syncedAt,
                null,
                List.of(),
                null,
                error,
                null,
                null);
    }

    private void finished(Connection of, SyncJobStatus status, Instant at) {
        SyncJob job = new SyncJob(
                workspace.getId(),
                of.getId(),
                IntegrationKind.GITHUB,
                SyncJobType.RECONCILIATION,
                SyncJobTrigger.SCHEDULED,
                null);
        job.setStatus(status);
        job.setFinishedAt(at);
        syncJobRepository.save(job);
    }

    /** One page with one sync job. */
    private OffsetPageDTO<SyncJobDTO> jobs(int page) {
        return required(webTestClient
                .get()
                .uri(
                        "/workspaces/{slug}/connections/{id}/sync/jobs?page={page}&size=1",
                        workspace.getWorkspaceSlug(),
                        connection.getId(),
                        page)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<OffsetPageDTO<SyncJobDTO>>() {})
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec statusRequest() {
        return webTestClient
                .get()
                .uri("/workspaces/{slug}/connections/{id}/sync", workspace.getWorkspaceSlug(), connection.getId())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange();
    }

    // SecurityContextHolder does not inherit into background threads; pass a token captured on the test thread.
    private WebTestClient.ResponseSpec triggerRequest(String bearerToken) {
        return triggerRequest(bearerToken, SyncJobType.RECONCILIATION);
    }

    private WebTestClient.ResponseSpec triggerRequest(String bearerToken, SyncJobType type) {
        return webTestClient
                .post()
                .uri("/workspaces/{slug}/connections/{id}/sync/jobs", workspace.getWorkspaceSlug(), connection.getId())
                .headers(h -> h.setBearerAuth(bearerToken))
                .bodyValue(new TriggerSyncJobRequestDTO(type))
                .exchange();
    }

    /** A trigger call made WHILE another job is running answers 200 with the still-active job. */
    private SyncJobDTO duplicateJobDuringRun(String bearerToken) {
        return required(triggerRequest(bearerToken)
                .expectStatus()
                .isOk()
                .expectBody(SyncJobDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private static <T> T required(@Nullable T value) {
        assertNotNull(value);
        return value;
    }
}
