package de.tum.cit.aet.hephaestus.work.integrations.outline.collection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Entries;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Entry;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Failed;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Part;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Text;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.webhook.OutlineWebhookClient;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.webhook.OutlineWebhookTestFixtures;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.MirrorState;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.SyncStatus;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.work.sync.api.ConnectionSyncStatusDTO;
import de.tum.cit.aet.hephaestus.work.sync.api.SyncResourceStateDTO;
import de.tum.cit.aet.hephaestus.work.sync.api.TriggerSyncJobRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.resource.VisibilityClass;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * End-to-end tests for {@link OutlineCollectionAdminController} and
 * {@link de.tum.cit.aet.hephaestus.connections.integrations.outline.connection.OutlineConnectionAdminController} — the
 * Outline admin surface. The guarded controllers and services run against a real Postgres via
 * {@link WebTestClient}; {@link OutlineApiClient} is mocked so live verification, candidates, and the
 * registration sync kick are observable without an Outline server.
 */
@TestPropertySource(properties = "hephaestus.integration.outline.enabled=true")
class OutlineCollectionAdminControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    AuthProperties authProperties;

    private static final String SERVER_URL = "https://outline.example.test";
    private static final String COLLECTION_ID = "col-1";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private OutlineCollectionRepository collectionRepository;

    @Autowired
    private OutlineDocumentRepository documentRepository;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private CredentialBundleConverter credentialConverter;

    @Autowired
    private OutlineContent outlineApiClient;

    @Autowired
    private OutlineWebhookClient outlineWebhookClient;

    private Workspace workspace;
    private long connectionId;

    @AfterEach
    void resetOutlineClient() {
        reset(outlineApiClient, outlineWebhookClient);
    }

    @BeforeEach
    void setUp() {
        reset(outlineApiClient, outlineWebhookClient);
        OutlineWebhookTestFixtures.acceptsSubscriptions(outlineWebhookClient);
        User owner = persistUser("outline-admin-owner-" + System.nanoTime());
        workspace = createWorkspace(
                "outline-admin-" + System.nanoTime(),
                "Outline Admin Test",
                "outline-admin-org",
                AccountType.ORG,
                owner);
        connectionId = seedActiveOutlineConnection(workspace);

        // The registration kick runs the real sync service against the mocked client off the request
        // thread; benign empty stubs keep that background pass a harmless no-op. The candidates path
        // uses the bounded (maxPages) overload, register and sync the one that reads each page. Stub both.
        lenient()
                .when(outlineApiClient.catalog(any(), any(OutlineContent.CatalogMode.class)))
                .thenReturn(new Entries(List.of(
                        new Entry(COLLECTION_ID, SERVER_URL, "Design", "col1", null, null, null, null, null, null))));
        lenient()
                .when(outlineApiClient.catalog(any(), eq(OutlineContent.Person.PICKER)))
                .thenReturn(new Entries(List.of(
                        new Entry(COLLECTION_ID, SERVER_URL, "Design", "col1", null, null, null, null, null, null))));
        lenient()
                .when(outlineApiClient.text(any(), eq(Part.DOCUMENTS), anyString(), any()))
                .thenReturn(new OutlineContent.Listing(List.of()));
        lenient()
                .when(outlineApiClient.text(any(), eq(Part.TREE), anyString(), any()))
                .thenReturn(new Text(JsonMapper.shared().writeValueAsString(List.of())));
    }

    @Test
    void shouldRequireTheFirstCollectionReadAndKeepItAcrossAnotherSourceFailure() {
        var reader = persistUser("testuser");
        ensureMembership(workspace, reader, WorkspaceRole.ADMIN);
        var other = createWorkspace(
                "setup-other-docs", "Engineering", "setup-other-docs", AccountType.ORG, persistUser("other-owner"));
        ensureMembership(other, reader, WorkspaceRole.ADMIN);
        var collection = new OutlineCollection();
        collection.setWorkspaceId(workspace.getId());
        collection.setConnectionId(connectionId);
        collection.setCollectionId("handbook");
        collectionRepository.saveAndFlush(collection);
        readSetup(workspace).expectBody().jsonPath("$.open").isEqualTo(true);
        collection.setDocumentsSyncedAt(Instant.now());
        collection.setSyncStatus(OutlineCollection.SyncStatus.COMPLETE);
        collectionRepository.saveAndFlush(collection);
        readSetup(workspace).expectBody().jsonPath("$.open").isEqualTo(false);
        readSetup(other).expectBody().jsonPath("$.open").isEqualTo(true);
        connectActivitySource(workspace, ensureGitHubProvider());
        var failed = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        ConnectionFixtures.report(failed, ConnectionProblemType.PROVIDER_SUSPENDED, Instant.now());
        connectionRepository.saveAndFlush(failed);
        readSetup(workspace)
                .expectBody()
                .jsonPath("$.open")
                .isEqualTo(false)
                .jsonPath("$.sources[?(@.reference.origin.provider == 'GITHUB')].failed")
                .isEqualTo(List.of(true))
                .jsonPath("$.sources[?(@.reference.origin.provider == 'GITHUB')].ready")
                .isEqualTo(List.of(false))
                .jsonPath("$.sources[?(@.reference.origin.provider == 'OUTLINE')].ready")
                .isEqualTo(List.of(true));
        var refused = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.OUTLINE)
                .orElseThrow();
        ConnectionFixtures.report(refused, ConnectionProblemType.CREDENTIAL_REFUSED, Instant.now());
        connectionRepository.saveAndFlush(refused);
        readSetup(workspace)
                .expectBody()
                .jsonPath("$.open")
                .isEqualTo(true)
                .jsonPath("$.sources[?(@.reference.origin.provider == 'OUTLINE')].firstRead")
                .isEqualTo(List.of(true))
                .jsonPath("$.sources[?(@.reference.origin.provider == 'OUTLINE')].usable")
                .isEqualTo(List.of(false));
    }

    private WebTestClient.ResponseSpec readSetup(Workspace workspace) {
        return webTestClient
                .get()
                .uri("/workspaces/{slug}/setup", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-token-for-test-user"))
                .exchange();
    }

    @Test
    @WithMentorUser
    @DisplayName("non-admin cannot reach the collection control plane → 403")
    void nonAdmin_forbidden() {
        User mentor = persistUser("mentor");
        ensureMembership(workspace, mentor, WorkspaceRole.MEMBER);

        listRequest().expectStatus().isForbidden().expectBody(Void.class);
        registerRequest(COLLECTION_ID).expectStatus().isForbidden().expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    @DisplayName("workspace without an ACTIVE Outline connection → 404 ProblemDetail everywhere")
    void withoutConnection_notFound() {
        ensureAdminMembership(workspace);
        connectionRepository.deleteById(connectionId);

        listRequest().expectStatus().isNotFound().expectBody(Void.class);
        registerRequest(COLLECTION_ID).expectStatus().isNotFound().expectBody(Void.class);
        // The unified sync-observability endpoints 404 the same way once the connection row is gone.
        webTestClient
                .get()
                .uri("/workspaces/{slug}/connections/{id}/sync", workspace.getWorkspaceSlug(), connectionId)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        webTestClient
                .post()
                .uri("/workspaces/{slug}/connections/{id}/sync/jobs", workspace.getWorkspaceSlug(), connectionId)
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new TriggerSyncJobRequestDTO(SyncJobType.RECONCILIATION))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void shouldChooseNoneOfTwoConnectionsForAnAddressThatNamesNone() {
        ensureAdminMembership(workspace);
        connectionId = seedActiveOutlineConnection(workspace, "team-2");

        listRequest().expectStatus().isEqualTo(HttpStatus.CONFLICT).expectBody(Void.class);
        registerRequest(COLLECTION_ID)
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody(Void.class);

        assertThat(collectionRepository.findByWorkspaceIdOrderByCreatedAtAsc(workspace.getId()))
                .isEmpty();
    }

    @Test
    @WithAdminUser
    @DisplayName("register verifies the id live, lands ENABLED+PENDING, round-trips through list, repeat is 200")
    void registerAndListRoundTrip() {
        ensureAdminMembership(workspace);

        OutlineCollectionDTO created = registerRequest(COLLECTION_ID)
                .expectStatus()
                .isCreated()
                // 201 points at the freshly minted item resource.
                .expectHeader()
                .location(authProperties.apiBaseUrl() + "/workspaces/" + workspace.getWorkspaceSlug()
                        + "/outline/collections/" + COLLECTION_ID)
                .expectBody(OutlineCollectionDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(created).isNotNull();
        assertThat(created.collectionId()).isEqualTo(COLLECTION_ID);
        assertThat(((ProviderReference.Visible) created.reference()).title()).isEqualTo("Design");
        assertThat(created.state()).isEqualTo(MirrorState.ENABLED);
        assertThat(created.syncStatus()).isEqualTo(SyncStatus.PENDING);

        List<OutlineCollectionDTO> listed = listRequest()
                .expectStatus()
                .isOk()
                .expectBodyList(OutlineCollectionDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(listed).hasSize(1);
        assertThat(listed.get(0).collectionId()).isEqualTo(COLLECTION_ID);

        // Idempotent repeat: same natural key answers 200, not a duplicate row.
        registerRequest(COLLECTION_ID).expectStatus().isOk().expectBody(Void.class);
        assertThat(collectionRepository.findByWorkspaceIdOrderByCreatedAtAsc(workspace.getId()))
                .hasSize(1);
    }

    @Test
    @WithAdminUser
    @DisplayName("list returns each mirrored collection with its live document count")
    void listCountsLiveDocuments() {
        ensureAdminMembership(workspace);
        seedCollection(MirrorState.ENABLED, SyncStatus.COMPLETE);
        seedDocument("doc-1");

        List<OutlineCollectionDTO> listed = listRequest()
                .expectStatus()
                .isOk()
                .expectBodyList(OutlineCollectionDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(listed).singleElement().satisfies(fetched -> {
            assertThat(fetched.collectionId()).isEqualTo(COLLECTION_ID);
            assertThat(fetched.documentCount()).isEqualTo(1L);
        });
    }

    @Test
    @WithAdminUser
    @DisplayName("register with an id the live list does not contain → 422 with a stable problem type")
    void registerUnknownCollection_unprocessable() {
        ensureAdminMembership(workspace);

        registerRequest("no-such-collection")
                .expectStatus()
                .isEqualTo(422)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.UNKNOWN_OUTLINE_COLLECTION.uri().toString());
        assertThat(collectionRepository.findByWorkspaceIdOrderByCreatedAtAsc(workspace.getId()))
                .isEmpty();
    }

    @Test
    @WithAdminUser
    @DisplayName("PATCH pauses and resumes; resume resets the sync status to PENDING")
    void patchState_pauseAndResume() {
        ensureAdminMembership(workspace);
        seedOpenCollection();

        OutlineCollectionDTO paused = patchState(COLLECTION_ID, MirrorState.PAUSED)
                .expectStatus()
                .isOk()
                .expectBody(OutlineCollectionDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(paused).isNotNull();
        assertThat(paused.state()).isEqualTo(MirrorState.PAUSED);
        assertThat(paused.syncStatus()).isEqualTo(SyncStatus.COMPLETE);
        assertThat(registeredCollection().getReaders().getVisibilityClass()).isEqualTo(VisibilityClass.UNPROVEN);

        OutlineCollectionDTO resumed = patchState(COLLECTION_ID, MirrorState.ENABLED)
                .expectStatus()
                .isOk()
                .expectBody(OutlineCollectionDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(resumed).isNotNull();
        assertThat(resumed.state()).isEqualTo(MirrorState.ENABLED);
        // The response reflects the synchronous transition: resume marks the drifted mirror PENDING so
        // the reconcile has something to converge. The sync is asked for only after this is committed, so it cannot
        // have run yet when the DTO is built.
        assertThat(resumed.syncStatus()).isEqualTo(SyncStatus.PENDING);

        OutlineCollection stored = registeredCollection();
        assertThat(stored.getReaders().getVisibilityClass()).isEqualTo(VisibilityClass.UNPROVEN);
        assertThat(stored.getState()).isEqualTo(MirrorState.ENABLED);
        // After commit the kicked sync runs (empty catalog in this test) and reconverges the collection
        // to COMPLETE — proving the after-commit kick actually observes the ENABLED+PENDING row it is
        // meant to sync, rather than racing the not-yet-committed transaction.
        assertThat(stored.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);

        patchState("no-such-collection", MirrorState.PAUSED)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    @DisplayName("PATCH cannot bring back a collection that Outline deleted, and cannot mark one as deleted")
    void patchState_deletedCollection() {
        ensureAdminMembership(workspace);
        seedCollection(MirrorState.DELETED, SyncStatus.COMPLETE);

        patchState(COLLECTION_ID, MirrorState.DELETED).expectStatus().isBadRequest();
        patchState(COLLECTION_ID, MirrorState.ENABLED)
                .expectStatus()
                .isEqualTo(422)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.UNKNOWN_OUTLINE_COLLECTION.uri().toString());

        assertThat(collectionRepository
                        .findByWorkspaceIdAndConnectionIdAndCollectionId(workspace.getId(), connectionId, COLLECTION_ID)
                        .orElseThrow()
                        .getState())
                .isEqualTo(MirrorState.DELETED);
    }

    @Test
    @WithAdminUser
    @DisplayName("DELETE removes the registry row and hard-deletes the collection's mirrored documents")
    void deleteErasesMirroredDocuments() {
        ensureAdminMembership(workspace);
        seedOpenCollection();
        var original = registeredCollection().selection();
        seedDocument("doc-1");
        seedDocument("doc-2");

        webTestClient
                .delete()
                .uri("/workspaces/{slug}/outline/collections/{id}", workspace.getWorkspaceSlug(), COLLECTION_ID)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        webTestClient
                .delete()
                .uri("/workspaces/{slug}/outline/collections/{id}", workspace.getWorkspaceSlug(), COLLECTION_ID)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(collectionRepository.findByWorkspaceIdAndConnectionIdAndCollectionId(
                        workspace.getId(), connectionId, COLLECTION_ID))
                .isEmpty();
        // Erase is the point: the mirrored bodies left the database, no tombstones remain.
        assertThat(documentRepository.findSnapshotsByWorkspaceIdAndConnectionId(workspace.getId(), connectionId))
                .isEmpty();

        registerRequest(COLLECTION_ID).expectStatus().isCreated().expectBody(Void.class);
        var selectedAgain = registeredCollection();
        assertThat(selectedAgain.getId()).isNotEqualTo(original.registrationId());
        assertThat(selectedAgain.getReaders().getVisibilityClass()).isEqualTo(VisibilityClass.UNPROVEN);
    }

    @Test
    @WithAdminUser
    @DisplayName("candidates flag mirrored collections; an Outline API failure surfaces as 502 ProblemDetail")
    void candidates_flagAndUpstreamFailure() {
        ensureAdminMembership(workspace);
        seedCollection(MirrorState.ENABLED, SyncStatus.COMPLETE);

        List<OutlineCollectionCandidateDTO> candidates = webTestClient
                .get()
                .uri("/workspaces/{slug}/outline/collections/candidates", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                // The live upstream view must never be cached by the browser or an intermediary.
                .expectHeader()
                .cacheControl(CacheControl.noStore())
                .expectBodyList(OutlineCollectionCandidateDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(candidates).hasSize(1);
        assertThat(candidates.get(0).alreadyMirrored()).isTrue();

        when(outlineApiClient.catalog(any(), eq(OutlineContent.Person.PICKER)))
                .thenReturn(new Failed("Could not reach the Outline server", true));
        webTestClient
                .get()
                .uri("/workspaces/{slug}/outline/collections/candidates", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isEqualTo(502)
                .expectBody()
                .jsonPath("$.title")
                .isEqualTo("Hephaestus could not reach the Outline server")
                .jsonPath("$.type")
                .isEqualTo(ProblemType.OUTLINE_UNREACHABLE.uri().toString());
    }

    @Test
    @WithAdminUser
    @DisplayName("the unified sync API reports webhook registration, live document count, and per-collection state "
            + "for Outline (absorbed status/sync endpoints)")
    void connectionStatusShape() {
        ensureAdminMembership(workspace);
        seedCollection(MirrorState.ENABLED, SyncStatus.COMPLETE);
        seedDocument("doc-live");
        OutlineDocument tombstoned = seedDocument("doc-gone");
        tombstoned.setDeletedAt(Instant.parse("2026-01-01T00:00:00Z"));
        tombstoned.setBodyMarkdown(null);
        tombstoned.setContentHash(null);
        tombstoned.setCreatedBySubject(null);
        tombstoned.setUpdatedBySubject(null);
        tombstoned.setCollaboratorSubjects(null);
        documentRepository.save(tombstoned);

        ConnectionSyncStatusDTO status = syncStatusRequest()
                .expectStatus()
                .isOk()
                .expectBody(ConnectionSyncStatusDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(status).isNotNull();
        // The seeded connection has no webhook subscription id → not registered.
        assertThat(status.webhookRegistered()).isFalse();
        assertThat(status.resourceCounts().total()).isEqualTo(1L);
        assertThat(status.resourceCounts().errored()).isZero();

        List<SyncResourceStateDTO> resources = syncResourcesRequest()
                .expectStatus()
                .isOk()
                .expectBodyList(SyncResourceStateDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(resources).hasSize(1);
        SyncResourceStateDTO resource = resources.get(0);
        // Only the live row counts; the tombstone is excluded.
        assertThat(resource.itemCount()).isEqualTo(1L);
        // No collection has finished a clean pass yet (documentsSyncedAt was never stamped by the seed).
        assertThat(resource.lastSyncedAt()).isNull();
        assertThat(resource.lastError()).isNull();
        assertThat(resource.state()).isEqualTo(SyncStatus.COMPLETE.name());

        // A pending collection and a sync error show up in the resource row.
        OutlineCollection stored = collectionRepository
                .findByWorkspaceIdAndConnectionIdAndCollectionId(workspace.getId(), connectionId, COLLECTION_ID)
                .orElseThrow();
        stored.setSyncStatus(SyncStatus.PENDING);
        stored.setLastSyncError("Outline /api/documents.export failed (HTTP 500)");
        collectionRepository.save(stored);

        ConnectionSyncStatusDTO withPending = syncStatusRequest()
                .expectStatus()
                .isOk()
                .expectBody(ConnectionSyncStatusDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(withPending).isNotNull();
        assertThat(withPending.resourceCounts().errored()).isEqualTo(1L);

        List<SyncResourceStateDTO> resourcesWithPending = syncResourcesRequest()
                .expectStatus()
                .isOk()
                .expectBodyList(SyncResourceStateDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(resourcesWithPending).hasSize(1);
        assertThat(resourcesWithPending.get(0).state()).isEqualTo(SyncStatus.PENDING.name());
        assertThat(resourcesWithPending.get(0).lastError())
                .isEqualTo("Outline /api/documents.export failed (HTTP 500)");

        // The manual trigger always answers 202.
        webTestClient
                .post()
                .uri("/workspaces/{slug}/connections/{id}/sync/jobs", workspace.getWorkspaceSlug(), connectionId)
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new TriggerSyncJobRequestDTO(SyncJobType.RECONCILIATION))
                .exchange()
                .expectStatus()
                .isAccepted()
                .expectBody(Void.class);
    }

    private WebTestClient.ResponseSpec syncStatusRequest() {
        return webTestClient
                .get()
                .uri("/workspaces/{slug}/connections/{id}/sync", workspace.getWorkspaceSlug(), connectionId)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange();
    }

    private WebTestClient.ResponseSpec syncResourcesRequest() {
        return webTestClient
                .get()
                .uri("/workspaces/{slug}/connections/{id}/sync/resources", workspace.getWorkspaceSlug(), connectionId)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange();
    }

    private WebTestClient.ResponseSpec listRequest() {
        return webTestClient
                .get()
                .uri("/workspaces/{slug}/outline/collections", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange();
    }

    private WebTestClient.ResponseSpec registerRequest(String collectionId) {
        return webTestClient
                .post()
                .uri("/workspaces/{slug}/outline/collections", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new RegisterOutlineCollectionRequestDTO(collectionId))
                .exchange();
    }

    private WebTestClient.ResponseSpec patchState(String collectionId, MirrorState state) {
        return webTestClient
                .patch()
                .uri("/workspaces/{slug}/outline/collections/{id}", workspace.getWorkspaceSlug(), collectionId)
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("state", state))
                .exchange();
    }

    private long seedActiveOutlineConnection(Workspace ws) {
        return seedActiveOutlineConnection(ws, "team-1");
    }

    private long seedActiveOutlineConnection(Workspace ws, String team) {
        Connection connection =
                new Connection(ws.getId(), IntegrationKind.OUTLINE, new OutlineConfig(SERVER_URL, team));

        connection.setCredentials(new BearerToken("outline-token", null), credentialConverter);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        return connectionRepository.save(connection).getId();
    }

    private OutlineCollection registeredCollection() {
        return collectionRepository
                .findByWorkspaceIdAndConnectionIdAndCollectionId(workspace.getId(), connectionId, COLLECTION_ID)
                .orElseThrow();
    }

    private void seedOpenCollection() {
        seedCollection(MirrorState.ENABLED, SyncStatus.COMPLETE);
        var registered = registeredCollection();
        registered.recordTeamAccess(registered.selection(), collectionRepository.databaseNow(), "read");
        collectionRepository.saveAndFlush(registered);
        assertThat(registeredCollection().getReaders().getVisibilityClass()).isEqualTo(VisibilityClass.PROVIDER_TEAM);
    }

    private void seedCollection(MirrorState state, SyncStatus syncStatus) {
        OutlineCollection collection = new OutlineCollection();
        collection.setWorkspaceId(workspace.getId());
        collection.setConnectionId(connectionId);
        collection.setCollectionId(COLLECTION_ID);
        collection.setName("Design");
        collection.setState(state);
        collection.setSyncStatus(syncStatus);
        collectionRepository.save(collection);
    }

    private OutlineDocument seedDocument(String documentId) {
        OutlineDocument document = new OutlineDocument();
        document.setWorkspaceId(workspace.getId());
        document.setConnectionId(connectionId);
        document.setCollectionId(COLLECTION_ID);
        document.setDocumentId(documentId);
        document.setTitle(documentId);
        document.setBodyMarkdown("# " + documentId);
        return documentRepository.save(document);
    }
}
