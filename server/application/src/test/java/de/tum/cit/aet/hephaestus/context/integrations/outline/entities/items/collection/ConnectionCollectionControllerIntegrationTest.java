package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.collection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineApiClient;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineApiClient.OutlineIdentity;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Entries;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Entry;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Failed;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Part;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Text;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection.MirrorState;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection.SyncStatus;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress.OutlineWebhookClient;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress.OutlineWebhookTestFixtures;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.context.sync.api.ConnectionSyncStatusDTO;
import de.tum.cit.aet.hephaestus.context.sync.api.SyncResourceStateDTO;
import de.tum.cit.aet.hephaestus.context.sync.api.TriggerSyncJobRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * End-to-end tests for {@link ConnectionCollectionController}. The guarded controller and its services run against a real Postgres via
 * {@link WebTestClient}; {@link OutlineApiClient} is mocked so live verification, candidates, and the
 * registration sync kick are observable without an Outline server.
 */
@TestPropertySource(properties = "hephaestus.integration.outline.enabled=true")
class ConnectionCollectionControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String SERVER_URL = "https://outline.example.test";
    private static final String COLLECTION_ID = "col-1";

    /** A sync first asks Outline which team and account its key has. */
    @MockitoBean(enforceOverride = true)
    private OutlineApiClient transport;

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
        ProviderUser owner = persistUser("outline-admin-owner-" + System.nanoTime());
        workspace = createWorkspace(
                "outline-admin-" + System.nanoTime(),
                "Outline Admin Test",
                "outline-admin-org",
                AccountType.ORG,
                owner);
        connectionId = seedOutlineConnection("team-1", ConnectionState.ACTIVE);
        lenient()
                .when(transport.validateToken(eq(SERVER_URL), anyString()))
                .thenReturn(new OutlineIdentity("team-1", "Design", "owner"));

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
                .when(outlineApiClient.collectionAccess(any(), anyString(), any()))
                .thenReturn(Optional.of(new OutlineContent.CollectionAccess(List.of(), List.of())));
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
        databaseTestUtils.saveInWorkspace(workspace.getId(), collectionRepository, collection);
        readSetup(workspace).expectBody().jsonPath("$.open").isEqualTo(true);
        collection.setDocumentsSyncedAt(Instant.now());
        collection.setSyncStatus(OutlineCollection.SyncStatus.COMPLETE);
        databaseTestUtils.saveInWorkspace(workspace.getId(), collectionRepository, collection);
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
        ProviderUser mentor = persistUser("mentor");
        ensureMembership(workspace, mentor, WorkspaceRole.MEMBER);

        listRequest().expectStatus().isForbidden().expectBody(Void.class);
        includeRequest(COLLECTION_ID).expectStatus().isForbidden().expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    @DisplayName("workspace without an ACTIVE Outline connection → 404 ProblemDetail everywhere")
    void withoutConnection_notFound() {
        ensureAdminMembership(workspace);
        connectionRepository.deleteById(connectionId);

        listRequest().expectStatus().isNotFound().expectBody(Void.class);
        includeRequest(COLLECTION_ID).expectStatus().isNotFound().expectBody(Void.class);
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
    void shouldRefuseEachChangeOnceTheConnectionHasEnded() {
        ensureAdminMembership(workspace);
        var connection = connectionRepository.findById(connectionId).orElseThrow();
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        connectionRepository.saveAndFlush(connection);

        listRequest()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.collections")
                .isEmpty();
        availableRequest().expectStatus().isEqualTo(409).expectBody(Void.class);
        includeRequest(COLLECTION_ID).expectStatus().isEqualTo(409).expectBody(Void.class);
        pauseRequest(COLLECTION_ID, true).expectStatus().isEqualTo(409).expectBody(Void.class);
        endRequest(COLLECTION_ID, "1").expectStatus().isEqualTo(409).expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void shouldNotFindTheConnectionOfAnotherWorkspaceOrAnotherTool() {
        ensureAdminMembership(workspace);
        seedCollection(MirrorState.ENABLED, SyncStatus.COMPLETE);
        var other = createWorkspace(
                "outline-other-" + System.nanoTime(),
                "Other",
                "outline-other-org",
                AccountType.ORG,
                persistUser("outline-other-owner-" + System.nanoTime()));
        ensureAdminMembership(other);
        collections(HttpMethod.GET, other, connectionId, "")
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        collections(HttpMethod.DELETE, other, connectionId, "/" + COLLECTION_ID + "?version=" + version())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        connectActivitySource(workspace, ensureGitHubProvider());
        var github = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        collections(HttpMethod.GET, workspace, github.getId(), "")
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(registeredCollection().getState()).isEqualTo(MirrorState.ENABLED);
    }

    @Test
    @WithAdminUser
    void shouldIncludeACollectionOnceAndRefuseOnlyTheUnknownOne() {
        ensureAdminMembership(workspace);

        includeRequest(COLLECTION_ID, "no-such-collection")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.results[0].nativeId")
                .isEqualTo(COLLECTION_ID)
                .jsonPath("$.results[0].collection.name")
                .isEqualTo("Design")
                .jsonPath("$.results[0].refusal")
                .doesNotExist()
                .jsonPath("$.results[1].collection")
                .doesNotExist()
                .jsonPath("$.results[1].refusal")
                .isNotEmpty();
        var included = registeredCollection();

        includeRequest(COLLECTION_ID)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.results[0].collection.version")
                .isEqualTo(included.getId().toString());
        assertThat(collectionsOf(connectionId)).hasSize(1);
    }

    @Test
    @WithAdminUser
    void shouldRefuseARequestThatNamesNoCollectionOrTooMany() {
        ensureAdminMembership(workspace);

        includeRequest().expectStatus().isBadRequest().expectBody(Void.class);
        includeRequest(" ").expectStatus().isBadRequest().expectBody(Void.class);
        includeRequest(IntStream.range(0, 21).mapToObj(Integer::toString).toArray(String[]::new))
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void shouldShowTheStateWithoutNumbersAndWithoutTheStoredError() {
        ensureAdminMembership(workspace);
        seedCollection(MirrorState.ENABLED, SyncStatus.COMPLETE);
        seedDocument("doc-1");
        listRequest()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.collections[0].state")
                .isEqualTo("reading")
                .jsonPath("$.collections[0].can")
                .isEqualTo(List.of("pause", "end"))
                .jsonPath("$..count")
                .isEmpty()
                .jsonPath("$..documentCount")
                .isEmpty();

        var stored = registeredCollection();
        stored.setLastSyncError("Could not read the document Salary plan");
        databaseTestUtils.saveInWorkspace(workspace.getId(), collectionRepository, stored);
        var failed = listRequest()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();
        assertThat(failed).contains("\"failed\"").doesNotContain("Salary plan");
    }

    @Test
    @WithAdminUser
    void shouldPauseAndResumeAndReadTheCollectionAgain() {
        ensureAdminMembership(workspace);
        seedOpenCollection();

        pauseRequest(COLLECTION_ID, true)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.state")
                .isEqualTo("paused")
                .jsonPath("$.can")
                .isEqualTo(List.of("resume", "end"));
        assertThat(registeredCollection().getPermission()).isNull();
        pauseRequest(COLLECTION_ID, true).expectStatus().isOk().expectBody(Void.class);

        pauseRequest(COLLECTION_ID, false).expectStatus().isOk().expectBody(Void.class);
        var stored = registeredCollection();
        assertThat(stored.getPermission()).isNull();
        assertThat(stored.getState()).isEqualTo(MirrorState.ENABLED);
        // The sync that the resume asked for has run, so it saw the committed row.
        assertThat(stored.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);

        pauseRequest("no-such-collection", true).expectStatus().isNotFound().expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void shouldNotResumeACollectionThatOutlineDeleted() {
        ensureAdminMembership(workspace);
        seedCollection(MirrorState.DELETED, SyncStatus.COMPLETE);

        listRequest()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.collections[0].state")
                .isEqualTo("not_found")
                .jsonPath("$.collections[0].can")
                .isEqualTo(List.of("end"));
        pauseRequest(COLLECTION_ID, false)
                .expectStatus()
                .isEqualTo(422)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.UNKNOWN_OUTLINE_COLLECTION.uri().toString());
        assertThat(registeredCollection().getState()).isEqualTo(MirrorState.DELETED);
    }

    @Test
    @WithAdminUser
    void shouldEraseTheDocumentsAtTheEndAndRefuseAnOldVersion() {
        ensureAdminMembership(workspace);
        seedOpenCollection();
        var first = version();
        seedDocument("doc-1");
        seedDocument("doc-2");

        endRequest(COLLECTION_ID, first).expectStatus().isNoContent().expectBody(Void.class);
        endRequest(COLLECTION_ID, first).expectStatus().isNoContent().expectBody(Void.class);
        assertThat(collectionsOf(connectionId)).isEmpty();
        // The bodies left the database, and no tombstones remain.
        assertThat(documentsOf(connectionId)).isEmpty();

        includeRequest(COLLECTION_ID).expectStatus().isOk().expectBody(Void.class);
        assertThat(version()).isNotEqualTo(first);
        assertThat(registeredCollection().getPermission()).isNull();
        endRequest(COLLECTION_ID, first).expectStatus().isEqualTo(409).expectBody(Void.class);
        assertThat(registeredCollection().getState()).isEqualTo(MirrorState.ENABLED);
    }

    /** Until its data is erased, an ended connection still holds the collection that a new one includes too. */
    @Test
    @WithAdminUser
    void shouldChangeOnlyTheCollectionOfTheNamedConnection() {
        ensureAdminMembership(workspace);
        long ended = seedOutlineConnection("team-before", "earlier-token", ConnectionState.ACTIVE);
        seedCollection(ended, MirrorState.ENABLED, SyncStatus.COMPLETE);
        seedDocument(ended, "doc-1");
        var former = connectionRepository.findById(ended).orElseThrow();
        ConnectionFixtures.reachState(former, ConnectionState.DISCONNECTED);
        connectionRepository.saveAndFlush(former);

        availableRequest()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.collections[0].nativeId")
                .isEqualTo(COLLECTION_ID);
        includeRequest(COLLECTION_ID).expectStatus().isOk().expectBody(Void.class);
        seedDocument("doc-1");
        pauseRequest(COLLECTION_ID, true).expectStatus().isOk().expectBody(Void.class);
        collections(HttpMethod.GET, workspace, ended, "")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.collections.length()")
                .isEqualTo(1)
                .jsonPath("$.collections[0].state")
                .isEqualTo("reading")
                .jsonPath("$.collections[0].can")
                .isEmpty();

        endRequest(COLLECTION_ID, version()).expectStatus().isNoContent().expectBody(Void.class);
        assertThat(collectionsOf(connectionId)).isEmpty();
        assertThat(documentsOf(connectionId)).isEmpty();
        assertThat(collectionsOf(ended)).hasSize(1);
        assertThat(documentsOf(ended)).hasSize(1);
    }

    @Test
    @WithAdminUser
    void shouldOfferOnlyWhatIsNotIncludedAndKeepTheListWhenOutlineFails() {
        ensureAdminMembership(workspace);
        availableRequest()
                .expectStatus()
                .isOk()
                // The answer is about now, so neither the browser nor an intermediary may keep it.
                .expectHeader()
                .cacheControl(CacheControl.noStore())
                .expectBody()
                .jsonPath("$.collections[0].nativeId")
                .isEqualTo(COLLECTION_ID);
        collections(HttpMethod.GET, workspace, connectionId, "/available?q=nothing")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.collections")
                .isEmpty();
        seedCollection(MirrorState.PAUSED, SyncStatus.COMPLETE);
        availableRequest()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.collections")
                .isEmpty();

        when(outlineApiClient.catalog(any(), eq(OutlineContent.Person.PICKER)))
                .thenReturn(new Failed("Could not reach the Outline server", true));
        availableRequest()
                .expectStatus()
                .isEqualTo(502)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.OUTLINE_UNREACHABLE.uri().toString());
        listRequest()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.collections.length()")
                .isEqualTo(1);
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
        tombstoned.getCollaboratorSubjects().clear();
        databaseTestUtils.saveInWorkspace(workspace.getId(), documentRepository, tombstoned);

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
        OutlineCollection stored = registeredCollection();
        stored.setSyncStatus(SyncStatus.PENDING);
        stored.setLastSyncError("Outline /api/documents.export failed (HTTP 500)");
        databaseTestUtils.saveInWorkspace(workspace.getId(), collectionRepository, stored);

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

    private WebTestClient.RequestBodySpec collections(HttpMethod method, Workspace in, long connection, String rest) {
        return webTestClient
                .method(method)
                .uri("/workspaces/" + in.getWorkspaceSlug() + "/connections/" + connection + "/collections" + rest)
                .headers(TestAuthUtils.withCurrentUser());
    }

    private WebTestClient.ResponseSpec listRequest() {
        return collections(HttpMethod.GET, workspace, connectionId, "").exchange();
    }

    private WebTestClient.ResponseSpec availableRequest() {
        return collections(HttpMethod.GET, workspace, connectionId, "/available")
                .exchange();
    }

    private WebTestClient.ResponseSpec includeRequest(String... nativeIds) {
        return collections(HttpMethod.POST, workspace, connectionId, "")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of(
                        "collections",
                        Arrays.stream(nativeIds)
                                .map(id -> Map.of("nativeId", id))
                                .toList()))
                .exchange();
    }

    private WebTestClient.ResponseSpec pauseRequest(String nativeId, boolean paused) {
        return collections(HttpMethod.PATCH, workspace, connectionId, "/" + nativeId)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("paused", paused))
                .exchange();
    }

    private WebTestClient.ResponseSpec endRequest(String nativeId, String version) {
        return collections(HttpMethod.DELETE, workspace, connectionId, "/" + nativeId + "?version=" + version)
                .exchange();
    }

    private String version() {
        return registeredCollection().getId().toString();
    }

    private long seedOutlineConnection(String team, ConnectionState state) {
        return seedOutlineConnection(team, "outline-token", state);
    }

    private long seedOutlineConnection(String team, String token, ConnectionState state) {
        Connection connection = ConnectionFixtures.outline(workspace.getId(), SERVER_URL, team);

        connection.setCredentials(new BearerToken(token, null), credentialConverter);
        ConnectionFixtures.reachState(connection, state);
        return connectionRepository.save(connection).getId();
    }

    private OutlineCollection registeredCollection() {
        return inWorkspace(() -> collectionRepository
                .findByWorkspaceIdAndConnectionIdAndCollectionId(workspace.getId(), connectionId, COLLECTION_ID)
                .orElseThrow());
    }

    /** A request selects its own workspace. Only the direct reads of this test need it. */
    private <T> T inWorkspace(Supplier<T> read) {
        return OrganizationJobs.workspace(workspace.getId()).call(read::get);
    }

    private List<OutlineCollection> collectionsOf(long connection) {
        return inWorkspace(() -> collectionRepository.findByWorkspaceIdAndConnectionId(workspace.getId(), connection));
    }

    private List<OutlineDocumentSnapshot> documentsOf(long connection) {
        return inWorkspace(
                () -> documentRepository.findSnapshotsByWorkspaceIdAndConnectionId(workspace.getId(), connection));
    }

    private void seedOpenCollection() {
        seedCollection(MirrorState.ENABLED, SyncStatus.COMPLETE);
        var registered = registeredCollection();
        registered.recordAccess(registered.selection(), collectionRepository.databaseNow(), "read");
        databaseTestUtils.saveInWorkspace(workspace.getId(), collectionRepository, registered);
        assertThat(registeredCollection().getPermission()).isEqualTo("read");
    }

    private void seedCollection(MirrorState state, SyncStatus syncStatus) {
        seedCollection(connectionId, state, syncStatus);
    }

    private void seedCollection(long connection, MirrorState state, SyncStatus syncStatus) {
        OutlineCollection collection = new OutlineCollection();
        collection.setWorkspaceId(workspace.getId());
        collection.setConnectionId(connection);
        collection.setCollectionId(COLLECTION_ID);
        collection.setName("Design");
        collection.setState(state);
        collection.setSyncStatus(syncStatus);
        databaseTestUtils.saveInWorkspace(workspace.getId(), collectionRepository, collection);
    }

    private OutlineDocument seedDocument(String documentId) {
        return seedDocument(connectionId, documentId);
    }

    private OutlineDocument seedDocument(long connection, String documentId) {
        OutlineDocument document = new OutlineDocument();
        document.setWorkspaceId(workspace.getId());
        document.setConnectionId(connection);
        document.setCollectionId(COLLECTION_ID);
        document.setDocumentId(documentId);
        document.setItemId(WorkFixtures.supply(workspace.getId(), connection, DocumentEvents.DOCUMENT, documentId, null)
                .itemId());
        document.setTitle(documentId);
        document.setBodyMarkdown("# " + documentId);
        return databaseTestUtils.saveInWorkspace(workspace.getId(), documentRepository, document);
    }
}
