package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.spi.HumanAccount;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.events.ItemEvent;
import de.tum.cit.aet.hephaestus.context.entities.events.ItemEventRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FoundBy;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ProviderOccasion;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineApiClient;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineApiClient.OutlineIdentity;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineClientModels;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.model.OutlineDocumentModel;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.model.OutlineNavigationNode;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.model.OutlineUser;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConnectionResolver;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Access;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Removal;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Resource;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Entries;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Entry;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Failed;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Part;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Text;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineWebhookClient;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineWebhookEvents;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.webhook.OutlineSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection.MirrorState;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection.SyncStatus;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentErasure;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository.Occurrence;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository.Stored;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.OutlineDocumentOpened;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs.OutlineMirrorRetentionService.Cleanup;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.OutlineWebhookEventHandler;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress.OutlineDeliveryFixture;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress.OutlineWebhookTestFixtures;
import de.tum.cit.aet.hephaestus.context.sync.SyncJob;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobRepository;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobRequest;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobService;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobStatus;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.context.sync.SyncRequests;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunRepository;
import de.tum.cit.aet.hephaestus.context.sync.SyncRuns;
import de.tum.cit.aet.hephaestus.context.sync.SyncTestSchedules;
import de.tum.cit.aet.hephaestus.context.sync.activity.ConnectionActivityRepository;
import de.tum.cit.aet.hephaestus.context.sync.inbox.InboxArrivals;
import de.tum.cit.aet.hephaestus.context.sync.inbox.PayloadParsingException;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventConsumer;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventDispatch;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.context.sync.inbox.StoredEventHandling;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredDisconnects;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.task.support.TaskExecutorAdapter;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Real-Postgres proof of the Outline document reconcile with the HTTP wire mocked at the client boundary
 * (the SSRF-guarded client cannot be pointed at a loopback mock server, so the seam under the network is
 * stubbed while the whole sync/mapping/persistence path runs for real).
 *
 * <p>Pinned properties: an initial sync mirrors every registered collection's documents and advances the
 * per-collection watermark to COMPLETE; a second sync with one changed {@code updatedAt} re-exports only
 * the changed document; a document removed upstream is tombstoned with its author fields cleared; a
 * collection that vanishes from {@code collections.list} records an error and keeps its documents.
 */
@TestPropertySource(
        properties = {
            "hephaestus.integration.outline.enabled=true",
            "hephaestus.integration.outline.allowed-origins=https://outline.example.test"
        })
class OutlineDocumentSyncIntegrationTest extends BaseIntegrationTest implements ServiceWorkspace {
    @Override
    public long serviceWorkspaceId() {
        return workspaceId;
    }

    private static final Instant RECEIVED_AT = Instant.parse("2026-11-10T10:00:00Z");

    private static final String SERVER_URL = "https://outline.example.test";
    private static final String COLLECTION_ID = "col-1";
    private static final String DOC_ONE = "doc-1";
    private static final String DOC_TWO = "doc-2";
    private static final Instant T0 = Instant.parse("2025-12-01T00:00:00Z");
    private static final Instant T1 = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant T2 = Instant.parse("2026-02-01T00:00:00Z");
    private static final Instant T3 = Instant.parse("2026-03-01T00:00:00Z");
    private static final OutlineUser AUTHOR = OutlineClientModels.user("user-1", "Ada Lovelace");
    private static final String V2_BODY = "# Alpha v2";

    @MockitoBean(enforceOverride = true)
    private OutlineApiClient transport;

    @Autowired
    private OrganizationJobs organizations;

    @Autowired
    private OutlineContent outlineApiClient;

    @Autowired
    private OutlineWebhookClient outlineWebhookClient;

    @Autowired
    private OutlineDocumentSyncService syncService;

    @Autowired
    private SyncRuns syncRuns;

    @Autowired
    private SyncRunRepository syncRunRepository;

    @Autowired
    private SyncConnections syncConnections;

    @Autowired
    private SyncRequests syncRequests;

    @Autowired
    private Integration<?, ?, OutlineWebhookEvents.Payload, ?> outline;

    @Autowired
    private OutlineDocumentRepository documentRepository;

    @Autowired
    private OutlineWorkRepository work;

    @Autowired
    private OutlineDocumentErasure documentErasure;

    @Autowired
    private OutlineMirrorWriter mirrorWriter;

    @Autowired
    private OutlineMirrorRetentionService retention;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private ConnectionLocks connectionLocks;

    @Autowired
    private OutlineCollectionRepository collectionRepository;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private OutlineConnectionResolver outlineConnections;

    @Autowired
    private ConnectionWebhooks connectionWebhooks;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private CredentialBundleConverter credentialConverter;

    @Autowired
    private SyncJobRepository syncJobRepository;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private ProviderEventDispatch inbox;

    @Autowired
    private ObjectMapper eventMapper;

    @Autowired
    private ProviderEventStore eventStore;

    @Autowired
    private ProviderEventConsumer consumer;

    @Autowired
    private ConnectionActivityRepository activity;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate eventJdbc;

    @Autowired
    private GitProviderRegistry providers;

    @Autowired
    private PeopleRegistry people;

    @Autowired
    private ItemEventRepository itemEvents;

    @Autowired
    private RestoredDisconnects restoredDisconnects;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    private long workspaceId;
    private long connectionId;

    @Autowired
    private Outline access;

    @Autowired
    private ConnectionProblemRecorder problems;

    @Autowired
    private ReplaceToken tokenReplacement;

    private WorkspaceConnectionRef source() {
        return new WorkspaceConnectionRef(IntegrationKind.OUTLINE, workspaceId, "team-1", connectionId);
    }

    private Access grant() {
        return access.access(workspaceId, connectionId).orElseThrow();
    }

    @AfterEach
    void resetOutlineClient() {
        reset(outlineApiClient, outlineWebhookClient);
    }

    @BeforeEach
    void setUp() {
        reset(outlineApiClient, outlineWebhookClient);
        OutlineWebhookTestFixtures.acceptsSubscriptions(outlineWebhookClient);
        when(transport.validateToken(eq(SERVER_URL), anyString()))
                .thenReturn(new OutlineIdentity("team-1", "Design", "owner"));
        databaseTestUtils.cleanDatabase();
        fixtureSql.first().bind().run(this::registerSource);
    }

    private void registerSource() {
        Workspace workspace = workspaceRepository.save(WorkspaceTestFixtures.activeWorkspace("outline-sync"));
        workspaceId = workspace.getId();

        Connection connection =
                new Connection(workspace.getId(), IntegrationKind.OUTLINE, new OutlineConfig(SERVER_URL, "team-1"));

        connection.setCredentials(new BearerToken("outline-token", null), credentialConverter);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connectionId = connectionRepository.saveAndFlush(connection).getId();

        OrganizationJobs.workspace(workspaceId).run(() -> {
            WorkFixtures.registerServer(workspaceId, connectionId);
            registerCollection();
        });

        lenient()
                .when(outlineApiClient.collectionAccess(any(), any(), any()))
                .thenReturn(Optional.of(new OutlineContent.CollectionAccess(List.of(), List.of())));
        // The registered collection is visible to the token unless a test says otherwise.
        lenient()
                .when(outlineApiClient.catalog(any(), any(OutlineContent.CatalogMode.class)))
                .thenReturn(new Entries(List.of(new Entry(
                        COLLECTION_ID, SERVER_URL, "Design", "col1", null, null, "Design docs", null, null, null))));
        lenient()
                .when(outlineApiClient.text(any(), eq(Part.MARKDOWN), eq(DOC_ONE), any()))
                .thenReturn(new Text("# Alpha"));
        lenient()
                .when(outlineApiClient.text(any(), eq(Part.MARKDOWN), eq(DOC_TWO), any()))
                .thenReturn(new Text("# Beta"));
    }

    private void registerCollection() {
        var registered = new OutlineCollection();
        registered.setWorkspaceId(workspaceId);
        registered.setConnectionId(connectionId);
        registered.setCollectionId(COLLECTION_ID);
        registered.setState(MirrorState.ENABLED);
        registered.setSyncStatus(SyncStatus.PENDING);
        databaseTestUtils.saveInWorkspace(workspaceId, collectionRepository, registered);
    }

    private void dispatchWebhook(ProviderEventStore.Claimed claimed, EventHandler handler) {
        var connection = outlineProof().prove(claimed.event());
        if (connection != null) {
            StoredEventHandling.dispatch(inbox, claimed, handler, connection, eventMapper, transactions);
        }
    }

    private OutlineDeliveryFixture outlineProof() {
        return new OutlineDeliveryFixture(outlineConnections, workspaceId);
    }

    @Autowired
    private OutlineWebhookEventHandler applicationHandler;

    /** The scheduled job of this connection, which runs on this thread. */
    private void runSync() {
        syncRuns.request(fullSync(), null);
    }

    private SyncJobRequest fullSync() {
        return new SyncJobRequest(
                workspaceId,
                connectionId,
                IntegrationKind.OUTLINE,
                SyncJobType.RECONCILIATION,
                SyncJobTrigger.SCHEDULED,
                null);
    }

    private void retireConnection() {
        var former = storedConnection(connectionId);
        ConnectionFixtures.reachState(former, ConnectionState.DISCONNECTED);
        former.setCredentials(null, credentialConverter);
        connectionRepository.saveAndFlush(former);
    }

    @Test
    void shouldFindNothingThroughTheOldReferenceAfterTheWorkspaceConnectedAnotherTeam() {
        var held = grant();
        retireConnection();
        long other = otherTeam();

        assertThat(access.accepts(held, Outline.Check.CURRENT)).isFalse();
        assertThat(access.access(workspaceId, connectionId)).isEmpty();
        assertThat(access.access(workspaceId, other).map(Access::connectionId)).contains(other);
    }

    @Test
    void shouldKeepWorkingAfterTheWorkspaceDisconnectedAnotherTeam() {
        saveBody(connectionId, COLLECTION_ID, "current body");
        long former = otherTeam();
        saveBody(former, COLLECTION_ID, "former body");
        var retired = storedConnection(former);
        ConnectionFixtures.reachState(retired, ConnectionState.DISCONNECTED);
        connectionRepository.saveAndFlush(retired);

        syncService.refreshDocument(grant(), "documents.delete", DOC_ONE, docOneNotice(), EventSteps.untracked());

        assertThat(bodyOf(connectionId)).isNull();
        assertThat(bodyOf(former)).isEqualTo("former body");
    }

    private @Nullable String bodyOf(long connection) {
        return documentRepository
                .findByWorkspaceIdAndConnectionIdAndDocumentId(workspaceId, connection, DOC_ONE)
                .orElseThrow()
                .getBodyMarkdown();
    }

    private long otherTeam() {
        var other = new Connection(
                workspaceId, IntegrationKind.OUTLINE, new OutlineConfig("https://other.example.test", "team-2"));
        ConnectionFixtures.reachState(other, ConnectionState.ACTIVE);
        long id = connectionRepository.saveAndFlush(other).getId();
        WorkFixtures.registerServer(workspaceId, id);
        return id;
    }

    @Test
    void shouldDiscardQueuedWorkAfterTheSameTeamReconnectsOnTheSameRow() {
        var queued = grant();
        registerRoute();
        var proof = outlineProof();
        var refresh = Objects.requireNonNull(proof.prove(OutlineDeliveryFixture.stored(
                connectionId, "outline.sub.documents~update", """
                    {"webhookSubscriptionId":"sub","event":"documents.update"}
                    """.getBytes(StandardCharsets.UTF_8), RECEIVED_AT)));
        assertThat(access.delivery(refresh)).isEqualTo(queued);
        var deletion = Objects.requireNonNull(proof.prove(OutlineDeliveryFixture.stored(
                connectionId,
                "outline.sub.documents~delete",
                """
                {"webhookSubscriptionId":"sub","event":"documents.delete","payload":{"id":"%s",
                "model":{"updatedAt":"%s","deletedAt":"%s"}}}
                """.formatted(DOC_ONE, T2, T2).getBytes(StandardCharsets.UTF_8),
                RECEIVED_AT)));
        retireConnection();
        var replacement = storedConnection(connectionId);
        ConnectionFixtures.reachState(replacement, ConnectionState.ACTIVE);
        replacement.setCredentials(new BearerToken("new-grant", null), credentialConverter);
        connectionRepository.saveAndFlush(replacement);
        saveBody(connectionId, COLLECTION_ID, "new body");
        assertThat(grant().grant().connection()).isEqualTo(queued.grant().connection());
        assertThat(grant().grant().lifecycleGeneration())
                .isGreaterThan(queued.grant().lifecycleGeneration());

        assertThatThrownBy(() -> access.delivery(refresh)).isInstanceOf(ConnectionEndedException.class);
        syncService.refreshDocument(queued, "documents.delete", DOC_ONE, docOneNotice(), EventSteps.untracked());
        syncService.refreshDocument(queued, "documents.delete", DOC_ONE, UNDATED, EventSteps.untracked());
        syncService.refreshCollectionCatalog(queued, EventSteps.untracked());
        syncService.syncPendingCollections(queued, null);
        syncService.syncWorkspace(queued, EventSteps.untracked());

        assertThat(documentById(DOC_ONE).getBodyMarkdown()).isEqualTo("new body");
        assertThat(onlyCollection().getLastSyncError()).isNull();
        retention.applyDeletion((Removal) access.delivery(deletion), EventSteps.untracked());
        assertThat(documentById(DOC_ONE).isDeleted()).isTrue();
        assertThat(bodyOf(connectionId)).isNull();
        verifyNoInteractions(outlineApiClient, outlineWebhookClient);
    }

    @ParameterizedTest
    @CsvSource({"PAUSED,true", "DELETED,true", "ENABLED,false"})
    void shouldRejectCollectionAccessWithoutAnEnabledCollectionAndRequestTime(String state, boolean stamped) {
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
                    owners.ofWorkspaceJob(workspaceId);
                    eventJdbc.update("""
            UPDATE outline.collection
            SET state = ?, permission = 'read',
                readers_synced_at = CASE WHEN ? THEN now() END
            WHERE workspace_id = ? AND connection_id = ? AND collection_id = ?
            """, state, stamped, workspaceId, connectionId, COLLECTION_ID);
                }))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_outline_collection_access");
    }

    @Test
    void shouldWithdrawCollectionAccessOnKeyReplacementAndRejectTheEarlierAnswer() {
        var old = grant();
        var registered = onlyCollection();
        registered.recordAccess(registered.selection(), collectionRepository.databaseNow(), "read");
        databaseTestUtils.saveInWorkspace(workspaceId, collectionRepository, registered);
        var before = onlyCollection();
        assertThat(before.getPermission()).isEqualTo("read");

        ConnectionFixtures.storeToken(
                tokenReplacement, connectionRepository, workspaceId, IntegrationKind.OUTLINE, "replacement");

        var after = onlyCollection();
        assertThat(after.getPermission()).isNull();
        assertThat(after.getReadersSyncedAt()).isNull();
        assertThat(after.selection().generation())
                .isGreaterThan(before.selection().generation());
        mirrorWriter.updateCollection(
                old,
                COLLECTION_ID,
                "catalog",
                row -> {
                    throw new AssertionError("The reply from the previous key reached the registration");
                },
                EventSteps.untracked());
    }

    @Test
    void shouldKeepTheCollectionWhenItsDeletionWasConfirmedWithAnEarlierKey() {
        var queued = grant();
        saveBody(connectionId, COLLECTION_ID, "keep this body");
        when(outlineApiClient.catalog(eq(queued), any())).thenReturn(new Entries(List.of()));
        when(outlineApiClient.collectionDeleted(eq(queued), eq(COLLECTION_ID), any()))
                .thenAnswer(call -> {
                    var current = storedConnection(connectionId);
                    current.setCredentials(new BearerToken("replacement", null), credentialConverter);
                    connectionRepository.saveAndFlush(current);
                    return OutlineContent.Deletion.YES;
                });

        syncService.syncWorkspace(queued, EventSteps.untracked());

        assertThat(grant().grant().credentialGeneration())
                .isGreaterThan(queued.grant().credentialGeneration());
        assertThat(onlyCollection().getState()).isEqualTo(MirrorState.ENABLED);
        assertThat(documentById(DOC_ONE).getBodyMarkdown()).isEqualTo("keep this body");
    }

    @Test
    void shouldRecheckTheGrantWhenAnUndatedDeletionReturnsAfterKeyRotation() {
        var queued = grant();
        saveBody(connectionId, COLLECTION_ID, "keep this body");
        when(outlineApiClient.text(any(), eq(Part.DOCUMENT), eq(DOC_ONE), any()))
                .thenAnswer(call -> {
                    var current = storedConnection(connectionId);
                    current.setCredentials(new BearerToken("replacement", null), credentialConverter);
                    connectionRepository.saveAndFlush(current);
                    return OutlineContent.Absent.INSTANCE;
                });

        syncService.refreshDocument(queued, "documents.delete", DOC_ONE, UNDATED, EventSteps.untracked());

        verify(outlineApiClient).text(any(), eq(Part.DOCUMENT), eq(DOC_ONE), any());
        verify(outlineApiClient, never()).text(eq(grant()), eq(Part.DOCUMENT), eq(DOC_ONE), any());
        assertThat(grant().grant().lifecycleGeneration())
                .isEqualTo(queued.grant().lifecycleGeneration());
        assertThat(grant().grant().credentialGeneration())
                .isGreaterThan(queued.grant().credentialGeneration());
        assertThat(documentById(DOC_ONE).getBodyMarkdown()).isEqualTo("keep this body");

        // A deletion with a time needs no answer of Outline.
        retention.applyDeletion(
                new Removal(grant().grant().connection(), Resource.DOCUMENT, DOC_ONE, T2), EventSteps.untracked());
        assertThat(documentById(DOC_ONE).isDeleted()).isTrue();
    }

    @Test
    void shouldApplyADeletionOnItsRetryWhenTheKeyIsReplacedWhileItIsHandled() {
        registerRoute();
        saveBody(connectionId, COLLECTION_ID, "delete this body");
        when(outlineApiClient.text(any(), eq(Part.DOCUMENT), eq(DOC_ONE), any()))
                .thenAnswer(call -> {
                    var current = storedConnection(connectionId);
                    current.setCredentials(new BearerToken("replacement", null), credentialConverter);
                    connectionRepository.saveAndFlush(current);
                    return OutlineContent.Absent.INSTANCE;
                })
                .thenReturn(OutlineContent.Absent.INSTANCE);
        var handler = applicationHandler;
        var deletion = OutlineDeliveryFixture.stored(
                connectionId,
                "outline.sub.documents~delete",
                "{\"webhookSubscriptionId\":\"sub\",\"event\":\"documents.delete\",\"payload\":{\"id\":\"%s\"}}"
                        .formatted(DOC_ONE)
                        .getBytes(StandardCharsets.UTF_8),
                RECEIVED_AT);
        long delivery = StoredEventHandling.leased(eventStore, eventJdbc, workspaceId, deletion.subject());
        var claimed = new ProviderEventStore.Claimed(delivery, workspaceId, deletion, 1, 0, 1, null);

        assertThatThrownBy(() -> dispatchWebhook(claimed, handler)).isInstanceOf(ConnectionEndedException.class);
        assertThat(bodyOf(connectionId)).isEqualTo("delete this body");

        dispatchWebhook(claimed, handler);

        assertThat(documentById(DOC_ONE).isDeleted()).isTrue();
        assertThat(bodyOf(connectionId)).isNull();
    }

    @Test
    void shouldApplyADatedDeletionWhileOutlineRefusesTheKey() {
        registerRoute();
        saveBody(connectionId, COLLECTION_ID, "delete this body");
        problems.report(connectionId, workspaceId, ConnectionProblemType.CREDENTIAL_REFUSED, false);
        var handler = applicationHandler;
        var deletion = OutlineDeliveryFixture.stored(
                connectionId,
                "outline.sub.documents~delete",
                """
                {"webhookSubscriptionId":"sub","event":"documents.delete","payload":{"id":"%s","model":
                {"id":"%s","collectionId":"%s","updatedAt":"%s","deletedAt":"%s"}}}
                """.formatted(DOC_ONE, DOC_ONE, COLLECTION_ID, T2, T2).getBytes(StandardCharsets.UTF_8),
                RECEIVED_AT);
        long delivery = StoredEventHandling.leased(eventStore, eventJdbc, workspaceId, deletion.subject());
        var claimed = new ProviderEventStore.Claimed(delivery, workspaceId, deletion, 1, 0, 1, null);

        dispatchWebhook(claimed, handler);

        assertThat(documentById(DOC_ONE).isDeleted()).isTrue();
        assertThat(bodyOf(connectionId)).isNull();
        verify(outlineApiClient, never()).text(any(), eq(Part.DOCUMENT), any(), any());
    }

    private void registerRoute() {
        ConnectionWebhookFixtures.store(
                transactions,
                connectionRepository,
                connectionWebhooks,
                workspaceId,
                connectionId,
                ConnectionWebhookFixtures.subscription("sub", "key/route"));
    }

    /** The edit arrived before the suspension and waits for the resume with the words of the document in it. */
    @ParameterizedTest
    @ValueSource(strings = {"documents.delete", "collections.delete"})
    void shouldApplyADeletionWhileTheWorkspaceIsSuspended(String event) {
        registerRoute();
        var row = saveBody(connectionId, COLLECTION_ID, "delete this body");
        // An earlier notice that Outline sent late already had the time of the deletion.
        row.setOutlineUpdatedAt(T2);
        databaseTestUtils.saveInWorkspace(workspaceId, documentRepository, row);
        long edit = received("documents.update", DOC_ONE, COLLECTION_ID, T1);
        long other = received("documents.update", DOC_TWO, "col-2", T1);
        String otherBefore = stateAndSize(other);
        eventJdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspaceId);
        String id = event.startsWith("documents") ? DOC_ONE : COLLECTION_ID;
        long delivery = received(event, id, COLLECTION_ID, T2);

        handle(delivery);

        assertThat(documentById(DOC_ONE).isDeleted()).isTrue();
        assertThat(bodyOf(connectionId)).isNull();
        assertThat(stateAndSize(edit)).isEqualTo("DONE 0");
        assertThat(stateAndSize(other)).isEqualTo(otherBefore).startsWith("QUEUED");
        assertThat(onlyCollection().getLastSyncError())
                .isEqualTo(event.startsWith("documents") ? null : "Collection was deleted in Outline");
        verifyNoInteractions(outlineApiClient);
    }

    @Test
    void shouldKeepTheEventsAndTheDocumentOfAnotherConnectionWithTheSameNumber() {
        registerRoute();
        saveBody(connectionId, COLLECTION_ID, "delete this body");
        long other = otherTeam();
        saveBody(other, COLLECTION_ID, "keep this body");
        long edit = received("documents.update", DOC_ONE, COLLECTION_ID, T1);
        long editAtOther = received("documents.update", DOC_ONE, COLLECTION_ID, T1);
        eventJdbc.update(
                "UPDATE provider_event SET connection_id = ? WHERE workspace_id = ? AND id = ?",
                other,
                workspaceId,
                editAtOther);
        String before = stateAndSize(editAtOther);

        handle(received("documents.delete", DOC_ONE, COLLECTION_ID, T2));

        assertThat(bodyOf(connectionId)).isNull();
        assertThat(stateAndSize(edit)).isEqualTo("DONE 0");
        assertThat(bodyOf(other)).isEqualTo("keep this body");
        assertThat(stateAndSize(editAtOther)).isEqualTo(before).startsWith("QUEUED");
    }

    /** Somebody restored and edited the document, and deleted it again, before the first deletion was handled. */
    @Test
    void shouldStillApplyTheNewerDeletionAfterAnOlderOne() {
        registerRoute();
        var row = saveBody(connectionId, COLLECTION_ID, "restored words");
        row.setOutlineUpdatedAt(T2);
        databaseTestUtils.saveInWorkspace(workspaceId, documentRepository, row);
        long older = received("documents.delete", DOC_ONE, COLLECTION_ID, T1);
        long newer = received("documents.delete", DOC_ONE, COLLECTION_ID, T3);

        handle(older);
        assertThat(bodyOf(connectionId)).isEqualTo("restored words");

        handle(newer);
        assertThat(bodyOf(connectionId)).isNull();
    }

    /**
     * Somebody deleted the document and restored it before Outline sent the notice of the deletion. The notice then has
     * the time of the restored document and no {@code deletedAt}.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepARestoredDocumentWhenTheNoticeOfItsDeletionIsLate(boolean suspended) {
        registerRoute();
        var row = saveBody(connectionId, COLLECTION_ID, "restored words");
        row.setOutlineUpdatedAt(T2);
        databaseTestUtils.saveInWorkspace(workspaceId, documentRepository, row);
        when(outlineApiClient.text(any(), eq(Part.DOCUMENT), eq(DOC_ONE), any()))
                .thenReturn(OutlineClientModels.info(docOneUpdate()));
        long late = received("documents.delete", DOC_ONE, COLLECTION_ID, T2, null);
        if (suspended) eventJdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspaceId);

        handle(late);

        assertThat(documentById(DOC_ONE).isDeleted()).isFalse();
        assertThat(bodyOf(connectionId)).isEqualTo("restored words");
        // Nobody asks Outline for a suspended workspace.
        verify(outlineApiClient, times(suspended ? 0 : 1)).text(any(), eq(Part.DOCUMENT), eq(DOC_ONE), any());
    }

    /** The event has the time of the stored document, one time with a collection and one time without. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRemoveADocumentWhenItIsUnpublished(boolean leavesItsCollection) {
        ConnectionWebhookFixtures.store(
                transactions,
                connectionRepository,
                connectionWebhooks,
                workspaceId,
                connectionId,
                ConnectionWebhookFixtures.subscription("sub", "key/route"));
        OutlineDocument stored = reconcileDocOne(T2, V2_BODY);
        assertThat(stored.getBodyMarkdown()).isEqualTo(V2_BODY);
        when(outlineApiClient.text(any(), eq(Part.READABLE_DOCUMENT), eq(DOC_ONE), any()))
                .thenReturn(OutlineClientModels.info(
                        OutlineClientModels.document(DOC_ONE, leavesItsCollection ? null : COLLECTION_ID, null, null)));

        handle(received("documents.unpublish", DOC_ONE, leavesItsCollection ? null : COLLECTION_ID, T2));

        OutlineDocument removed = documentById(DOC_ONE);
        assertThat(removed.isDeleted()).isTrue();
        assertThat(removed.getBodyMarkdown()).isNull();
        assertThat(removed.getContentHash()).isNull();
        assertThat(removed.getCollaboratorSubjects()).isEmpty();
        assertThat(removed.getTitle()).isNull();
    }

    /** Stores a delivery as the receiver does, and returns the event. Each document has private words. */
    private long received(String event, String id, @Nullable String collectionId, Instant at) {
        return received(event, id, collectionId, at, event.equals("documents.delete") ? at : null);
    }

    private long received(
            String event, String id, @Nullable String collectionId, Instant at, @Nullable Instant deletedAt) {
        var json = JsonMapper.builder().build();
        var deriver = new OutlineSubjectKeyDeriver(json);
        byte[] body = """
            {"webhookSubscriptionId":"sub","event":"%s","createdAt":"%s","payload":{"id":"%s","model":
            {"id":"%s","collectionId":%s,"updatedAt":"%s","deletedAt":%s,"text":"private words"}}}
            """.formatted(
                        event,
                        at,
                        id,
                        id,
                        collectionId == null ? "null" : "\"" + collectionId + "\"",
                        at,
                        deletedAt == null ? "null" : "\"" + deletedAt + "\"")
                .getBytes(StandardCharsets.UTF_8);
        byte[] content = deriver.contentToStore(body);
        var verified = deriver.read(json.readTree(content), "key/route");
        String key = UUID.randomUUID().toString();
        eventStore.store(List.of(new InboxArrivals.Arrival(
                workspaceId,
                IntegrationKind.OUTLINE,
                verified.subject(),
                key,
                verified.onlyRemoves(),
                new ProviderEvent.Details(
                        null,
                        null,
                        new ProviderEvent.Subscription("key/route"),
                        verified.about(),
                        Map.of(),
                        connectionId),
                content)));
        return Objects.requireNonNull(eventJdbc.queryForObject(
                "SELECT id FROM provider_event WHERE workspace_id = ? AND delivery_key = ?",
                Long.class,
                workspaceId,
                key));
    }

    /** Claims the event, handles it and ends it, if it still waits. */
    private void handle(long event) {
        int claimed = eventJdbc.update(
                "UPDATE provider_event SET state = 'LEASED', lease_epoch = 1,"
                        + " leased_until = clock_timestamp() + interval '5 minutes' WHERE workspace_id = ? AND id = ? AND state = 'QUEUED'",
                workspaceId,
                event);
        if (claimed == 0) return;
        var stored = eventJdbc.queryForObject(
                "SELECT subject, payload FROM provider_event WHERE workspace_id = ? AND id = ?",
                (row, line) -> OutlineDeliveryFixture.claimed(
                        event,
                        workspaceId,
                        connectionId,
                        row.getString("subject"),
                        row.getBytes("payload"),
                        RECEIVED_AT),
                workspaceId,
                event);
        dispatchWebhook(Objects.requireNonNull(stored), applicationHandler);
        eventJdbc.update(
                "UPDATE provider_event SET state = 'DONE', leased_until = NULL, ended_at = clock_timestamp() WHERE workspace_id = ? AND id = ?",
                workspaceId,
                event);
    }

    private String stateAndSize(long event) {
        return Objects.requireNonNull(eventJdbc.queryForObject(
                "SELECT state || ' ' || octet_length(payload) FROM provider_event WHERE workspace_id = ? AND id = ?",
                String.class,
                workspaceId,
                event));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldSkipALockedWorkspaceAndRecheckSuspensionOnRetry(boolean suspend) {
        var queued = grant();
        var attempts = new AtomicInteger();
        Runnable write = () -> mirrorWriter.upsertDocument(
                queued,
                DOC_TWO,
                T1,
                doc -> {
                    attempts.incrementAndGet();
                    doc.setCollectionId(COLLECTION_ID);
                    doc.setCreatedBySubject("waiting-author");
                    doc.setCreatedByName("Author");
                },
                EventSteps.untracked());
        transactions.executeWithoutResult(status -> {
            var workspace = workspaceRepository.findByIdForUpdate(workspaceId).orElseThrow();
            var pending = CompletableFuture.runAsync(OrganizationJobs.capture(write));
            // The mirror must skip a locked workspace before taking the connection or inserting the item.
            assertThatThrownBy(() -> pending.get(5, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(ObjectOptimisticLockingFailureException.class);
            assertThat(attempts.get()).isEqualTo(2);
            assertThat(eventJdbc.queryForObject(
                            "SELECT id FROM connection WHERE workspace_id = ? AND id = ? FOR UPDATE NOWAIT",
                            Long.class,
                            workspaceId,
                            connectionId))
                    .isEqualTo(connectionId);
            if (suspend) lifecycle.suspendWorkspace(workspace.getWorkspaceSlug());
        });
        assertThat(documentRepository.findSnapshotByDocumentId(workspaceId, connectionId, DOC_TWO))
                .isEmpty();
        write.run();
        assertThat(documentRepository
                        .findSnapshotByDocumentId(workspaceId, connectionId, DOC_TWO)
                        .isPresent())
                .isEqualTo(!suspend);
    }

    @Test
    void shouldWaitForTheWorkspaceBeforeItLocksTheConnectionForAnEvent() throws Exception {
        var queued = grant();
        var document = saveBody(connectionId, COLLECTION_ID, "saved");
        document.setContentHash("saved-hash");
        var snapshot = OutlineDocumentSnapshot.of(
                databaseTestUtils.saveInWorkspace(workspaceId, documentRepository, document));
        var recorded = transactions.execute(status -> {
            assertThat(workspaceRepository.findByIdForUpdate(workspaceId)).isPresent();
            var pending = CompletableFuture.supplyAsync(
                    OrganizationJobs.captureSupplier(() -> observeUpdate(queued, snapshot)));
            Awaitility.await().pollInSameThread().atMost(Duration.ofSeconds(10)).until(() -> {
                // The statistics view keeps the sessions of its first read in a transaction, and the waiter can open a
                // new one.
                eventJdbc.execute("SELECT pg_stat_clear_snapshot()");
                return Boolean.TRUE.equals(eventJdbc.queryForObject(
                        "SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE pg_backend_pid() ="
                                + " ANY(pg_blocking_pids(pid)))",
                        Boolean.class));
            });
            // A purge takes the connection next. The recorder must not hold it while it waits for the workspace.
            assertThat(eventJdbc.queryForObject(
                            "SELECT id FROM connection WHERE workspace_id = ? AND id = ? FOR UPDATE NOWAIT",
                            Long.class,
                            workspaceId,
                            connectionId))
                    .isEqualTo(connectionId);
            return pending;
        });
        assertThat(Objects.requireNonNull(recorded).get(30, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void shouldMarkTheCollectionAsDeletedAndClearEachDocument() {
        saveBody(connectionId, COLLECTION_ID, "Alpha one");
        OutlineDocument edited = document(DOC_TWO, COLLECTION_ID, "Alpha two");
        edited.setTitle("Private title");
        edited.setSlug("private-title");
        edited.setCollectionSlug("private-collection");
        edited.setContentHash("hash");
        edited.setCreatedBySubject("user-1");
        edited.setCreatedByName("Ada Lovelace");
        edited.setUpdatedBySubject("user-2");
        edited.setUpdatedByName("Grace Hopper");
        edited.setCollaboratorSubjects(List.of("user-1", "user-2"));
        edited.setOutlineUpdatedAt(T3);
        databaseTestUtils.saveInWorkspace(workspaceId, documentRepository, edited);
        documentRepository.saveAndFlush(document("doc-3", "col-2", "Alpha three"));

        mirrorWriter.markCollectionDeleted(new Cleanup(grant(), onlyCollection()), EventSteps.untracked());

        assertThat(onlyCollection().getState()).isEqualTo(MirrorState.DELETED);
        assertThat(documentById("doc-3").getBodyMarkdown()).isEqualTo("Alpha three");
        assertThat(documentById(DOC_ONE).isDeleted()).isTrue();
        assertThat(documentById(DOC_ONE).getBodyMarkdown()).isNull();
        OutlineDocument cleared = documentById(DOC_TWO);
        assertThat(cleared.isDeleted()).isTrue();
        assertThat(cleared.getBodyMarkdown()).isNull();
        assertThat(cleared.getTitle()).isNull();
        assertThat(cleared.getSlug()).isNull();
        assertThat(cleared.getCollectionSlug()).isNull();
        assertThat(cleared.getContentHash()).isNull();
        assertThat(cleared.getCreatedBySubject()).isNull();
        assertThat(cleared.getCreatedByName()).isNull();
        assertThat(cleared.getUpdatedBySubject()).isNull();
        assertThat(cleared.getUpdatedByName()).isNull();
        assertThat(cleared.getCollaboratorSubjects()).isEmpty();
        // The deletion of the collection is not a version of the document.
        assertThat(cleared.getOutlineUpdatedAt()).isEqualTo(T3);
        assertThat(cleared.getVersion()).isEqualTo(edited.getVersion() + 1);
    }

    /** Another write holds both documents: it edits one, and moves the other out of the collection. */
    @Test
    void shouldWaitForAWriteAndClearOnlyWhatIsStillInTheDeletedCollection() throws Exception {
        saveBody(connectionId, COLLECTION_ID, "moved words");
        databaseTestUtils.saveInWorkspace(workspaceId, documentRepository, document(DOC_TWO, COLLECTION_ID, "words"));
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        CompletableFuture<Void> write =
                CompletableFuture.runAsync(OrganizationJobs.capture(() -> transactions.executeWithoutResult(status -> {
                    owners.ofWorkspaceJob(workspaceId);
                    eventJdbc.update(
                            "UPDATE outline.document SET collection_id = 'col-2', version = version + 1"
                                    + " WHERE workspace_id = ? AND document_id = ?",
                            workspaceId,
                            DOC_ONE);
                    eventJdbc.update(
                            "UPDATE outline.document SET body_markdown = 'edited words', version = version + 1"
                                    + " WHERE workspace_id = ? AND document_id = ?",
                            workspaceId,
                            DOC_TWO);
                    held.countDown();
                    await(release);
                })));
        await(held);
        var source = new Cleanup(grant(), onlyCollection());
        CompletableFuture<Void> mark = CompletableFuture.runAsync(
                OrganizationJobs.capture(() -> mirrorWriter.markCollectionDeleted(source, EventSteps.untracked())));
        awaitRowLockWait("UPDATE", "outline.document", mark);
        assertThat(onlyCollection().getState())
                .as("the mark waits for the documents")
                .isEqualTo(MirrorState.ENABLED);

        release.countDown();
        write.get(30, TimeUnit.SECONDS);
        mark.get(30, TimeUnit.SECONDS);

        assertThat(documentById(DOC_ONE).getBodyMarkdown()).isEqualTo("moved words");
        assertThat(documentById(DOC_ONE).isDeleted()).isFalse();
        assertThat(documentById(DOC_TWO).getBodyMarkdown()).isNull();
        assertThat(documentById(DOC_TWO).isDeleted()).isTrue();
    }

    @Test
    void shouldClearAMarkedCollectionThatTheCatalogLists() {
        saveBody(connectionId, COLLECTION_ID, "words");
        OutlineCollection marked = onlyCollection();
        marked.setState(MirrorState.DELETED);
        databaseTestUtils.saveInWorkspace(workspaceId, collectionRepository, marked);
        stubCollection(List.of(DOC_ONE, DOC_TWO), T1, T1);

        runSync();

        assertThat(mirroredRows()).singleElement().satisfies(row -> {
            assertThat(row.isDeleted()).isTrue();
            assertThat(row.getBodyMarkdown()).isNull();
        });
        assertThat(onlyCollection().getState()).isEqualTo(MirrorState.DELETED);
        assertThat(onlyCollection().getName()).isNull();
        verify(outlineApiClient, never()).text(any(), eq(Part.MARKDOWN), any(), any());
    }

    /** The sync read the document before the deletion of its collection, and stores it after. */
    @Test
    void shouldNotStoreADocumentAfterItsCollectionWasDeleted() {
        var registered = onlyCollection();
        registered.recordAccess(registered.selection(), collectionRepository.databaseNow(), "read_write");
        databaseTestUtils.saveInWorkspace(workspaceId, collectionRepository, registered);
        saveBody(connectionId, COLLECTION_ID, "words of the first document");
        retention.applyDeletion(
                new Removal(grant().grant().connection(), Resource.COLLECTION, COLLECTION_ID, T1),
                EventSteps.untracked());

        for (String document : List.of(DOC_ONE, DOC_TWO)) {
            mirrorWriter.upsertDocument(
                    grant(),
                    document,
                    T2,
                    doc -> {
                        doc.setCollectionId(COLLECTION_ID);
                        doc.setBodyMarkdown("words from before the deletion");
                        doc.setOutlineUpdatedAt(T2);
                        doc.setDeletedAt(null);
                    },
                    EventSteps.untracked());
        }

        assertThat(mirroredRows()).singleElement().satisfies(row -> {
            assertThat(row.isDeleted()).isTrue();
            assertThat(row.getBodyMarkdown()).isNull();
        });
        assertThat(onlyCollection().getState()).isEqualTo(MirrorState.DELETED);
        assertThat(onlyCollection().getPermission()).isNull();
    }

    @Test
    void shouldRollBackRosterAdmissionWhenTheCollectionWasRemoved() {
        var author = PersonIdentity.of(providers.resolveServerId("OUTLINE", SERVER_URL), "removed-author", "team-1");
        assertThat(people.findHuman(author)).isEmpty();
        assertThat(mirrorWriter.upsertDocument(
                        grant(),
                        DOC_TWO,
                        T1,
                        doc -> {
                            doc.setCollectionId("removed-collection");
                            doc.setCreatedBySubject("removed-author");
                            doc.setCreatedByName("Author");
                        },
                        EventSteps.untracked()))
                .isNull();
        assertThat(people.findHuman(author)).isEmpty();
        assertThat(documentRepository.findSnapshotByDocumentId(workspaceId, connectionId, DOC_TWO))
                .isEmpty();
    }

    /** The first try of the pass meets a change of the connection that takes longer than both attempts. */
    @Test
    void shouldStoreADocumentInTheSamePassWhenALockSkippedItFirst() throws Exception {
        stubCollection(List.of(DOC_ONE, DOC_TWO), T1, T2);
        var change = new CompletableFuture<HeldTransaction>();
        when(outlineApiClient.text(any(), eq(Part.MARKDOWN), eq(DOC_TWO), any()))
                .thenAnswer(call -> {
                    if (!change.isDone()) {
                        change.complete(HeldTransaction.holdIn(
                                transactions,
                                eventJdbc,
                                () -> connectionRepository.acquireLifecycleLock(connectionId, workspaceId)));
                    }
                    return new Text("# Beta");
                });

        var pass = CompletableFuture.runAsync(OrganizationJobs.capture(this::runSync));
        change.get(20, TimeUnit.SECONDS)
                .commitAfter(
                        pass,
                        () -> assertThat(
                                        documentRepository.findSnapshotByDocumentId(workspaceId, connectionId, DOC_TWO))
                                .isEmpty());
        pass.get(30, TimeUnit.SECONDS);

        assertThat(documentById(DOC_TWO).getBodyMarkdown()).isEqualTo("# Beta");
        assertThat(onlyCollection().getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
        verify(outlineApiClient, times(1)).text(any(), eq(Part.MARKDOWN), eq(DOC_ONE), any());
        verify(outlineApiClient, times(2)).text(any(), eq(Part.MARKDOWN), eq(DOC_TWO), any());
    }

    @Test
    void shouldFinishBothAttemptsBeforeAConcurrentLifecycleLockIsReleased() throws Exception {
        var queued = grant();
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var lock =
                CompletableFuture.runAsync(OrganizationJobs.capture(() -> transactions.executeWithoutResult(status -> {
                    connectionRepository.acquireLifecycleLock(connectionId, workspaceId);
                    held.countDown();
                    await(release);
                })));
        try {
            await(held);
            var attempts = new AtomicInteger();
            var write = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(
                    () -> Optional.ofNullable(mirrorWriter.upsertDocument(
                            queued,
                            DOC_TWO,
                            T1,
                            doc -> {
                                attempts.incrementAndGet();
                                doc.setCollectionId(COLLECTION_ID);
                                doc.setTitle("Contended");
                            },
                            EventSteps.untracked()))));
            assertThatThrownBy(() -> write.get(5, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(ObjectOptimisticLockingFailureException.class);
            assertThat(attempts.get()).isEqualTo(2);
        } finally {
            release.countDown();
            lock.get(30, TimeUnit.SECONDS);
        }
        assertThat(documentRepository.findSnapshotByDocumentId(workspaceId, connectionId, DOC_TWO))
                .isEmpty();
    }

    @Test
    void shouldRecordOnlyTheCurrentGrantAfterRotationBetweenMirrorAndEventTransactions() {
        var queued = grant();
        var document = saveBody(connectionId, COLLECTION_ID, "saved");
        document.setContentHash("saved-hash");
        var snapshot = OutlineDocumentSnapshot.of(
                databaseTestUtils.saveInWorkspace(workspaceId, documentRepository, document));
        var current = storedConnection(connectionId);
        current.setCredentials(new BearerToken("replacement", null), credentialConverter);
        connectionRepository.saveAndFlush(current);

        long delivery = StoredEventHandling.leased(eventStore, eventJdbc, workspaceId, "outline.sub.documents~update");
        StoredEventHandling.dispatch(inbox, delivery, 1, RECEIVED_AT, attempt -> {
            assertThat(observeUpdate(queued, snapshot)).isFalse();
        });
        assertNoDocumentEvent(document);
        assertThat(observeUpdate(grant(), snapshot)).isTrue();
        assertThat(itemEvents.findByWorkspaceIdAndItemIdAndNameAndItemVersionAndPartTypeAndPartKey(
                        workspaceId,
                        Objects.requireNonNull(document.getItemId()),
                        EventType.NEW_VERSION.wire(),
                        snapshot.itemVersion("saved-hash").value(),
                        null,
                        null))
                .isPresent();
    }

    @Test
    void shouldRollBackAWriteIfTheGrantChangesInsideTheMirrorTransaction() {
        var queued = grant();
        saveBody(connectionId, COLLECTION_ID, "saved");
        var write = new AtomicInteger();
        assertThatThrownBy(() -> mirrorWriter.upsertDocument(
                        queued,
                        DOC_ONE,
                        T2,
                        doc -> {
                            write.incrementAndGet();
                            doc.setBodyMarkdown("stale");
                            var current = storedConnection(connectionId);
                            current.setCredentials(new BearerToken("different", null), credentialConverter);
                            connectionRepository.saveAndFlush(current);
                        },
                        EventSteps.untracked()))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(write.get()).isEqualTo(2);
        assertThat(grant()).isEqualTo(queued);
        assertThat(documentById(DOC_ONE).getBodyMarkdown()).isEqualTo("saved");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldNotWriteAnExportThatReturnsAfterDisconnectOrKeyRotation(boolean disconnect) {
        var queued = grant();
        saveBody(connectionId, COLLECTION_ID, "keep this body");
        when(outlineApiClient.text(any(), eq(Part.DOCUMENT), eq(DOC_ONE), any()))
                .thenReturn(OutlineClientModels.info(docOneUpdate()));
        when(outlineApiClient.text(any(), eq(Part.MARKDOWN), eq(DOC_ONE), any()))
                .thenAnswer(call -> {
                    if (disconnect) {
                        retireConnection();
                    } else {
                        var current = storedConnection(connectionId);
                        current.setCredentials(new BearerToken("replacement", null), credentialConverter);
                        connectionRepository.saveAndFlush(current);
                    }
                    return new Text("stale body");
                });

        syncService.refreshDocument(queued, "documents.update", DOC_ONE, docOneNotice(), EventSteps.untracked());

        verify(outlineApiClient).text(any(), eq(Part.MARKDOWN), eq(DOC_ONE), any());
        if (disconnect) {
            assertThat(access.access(workspaceId, connectionId)).isEmpty();
        } else {
            verify(outlineApiClient, never()).text(eq(grant()), eq(Part.MARKDOWN), eq(DOC_ONE), any());
            assertThat(grant().grant().credentialGeneration())
                    .isGreaterThan(queued.grant().credentialGeneration());
        }
        assertThat(documentById(DOC_ONE).getBodyMarkdown()).isEqualTo("keep this body");
    }

    @Test
    void shouldKeepAnEarlierDeletionFromErasingTheReplacementAfterRecovery() {
        var queued = grant();
        long first = saveBody(connectionId, COLLECTION_ID, "restored body").getId();
        assertThat(restoredDisconnects.disconnectAgain(workspaceId, connectionId, Instant.now()))
                .isTrue();
        assertThat(documentRepository.existsByWorkspaceIdAndId(workspaceId, first))
                .isFalse();

        var replacement = storedConnection(connectionId);
        ConnectionFixtures.reachState(replacement, ConnectionState.ACTIVE);
        replacement.setCredentials(new BearerToken("new-grant", null), credentialConverter);
        connectionRepository.saveAndFlush(replacement);
        var second = saveBody(connectionId, COLLECTION_ID, "new body");

        syncService.refreshDocument(queued, "documents.delete", DOC_ONE, docOneNotice(), EventSteps.untracked());

        assertThat(documentRepository.findByWorkspaceIdAndId(workspaceId, second.getId()))
                .map(OutlineDocument::getBodyMarkdown)
                .contains("new body");
        verifyNoInteractions(outlineApiClient, outlineWebhookClient);
    }

    private OutlineDocument saveBody(long id, String collectionId, String body) {
        var row = document(id, DOC_ONE, collectionId, body);
        return databaseTestUtils.saveInWorkspace(workspaceId, documentRepository, row);
    }

    private OutlineDocument document(String documentId, String collectionId, String body) {
        return document(connectionId, documentId, collectionId, body);
    }

    private OutlineDocument document(long connection, String documentId, String collectionId, String body) {
        var row = new OutlineDocument();
        row.setWorkspaceId(workspaceId);
        row.setConnectionId(connection);
        row.setDocumentId(documentId);
        row.setItemId(WorkFixtures.supply(
                        row.getWorkspaceId(), row.getConnectionId(), DocumentEvents.DOCUMENT, row.getDocumentId(), null)
                .itemId());
        row.setCollectionId(collectionId);
        row.setBodyMarkdown(body);
        return row;
    }

    private Connection storedConnection(long id) {
        return connectionRepository.findByIdAndWorkspaceId(id, workspaceId).orElseThrow();
    }

    @Test
    void shouldFinishTheEventAfterTheMirrorCommittedWithTheTimeOutlineUpdatedTheDocument() {
        long delivery = StoredEventHandling.leased(eventStore, eventJdbc, workspaceId, "outline.sub.documents~update");
        assertThatThrownBy(() -> StoredEventHandling.dispatch(inbox, delivery, 1, RECEIVED_AT, attempt -> {
                    mirrorWriter.upsertDocument(
                            grant(),
                            DOC_ONE,
                            T2,
                            document -> {
                                document.setCollectionId(COLLECTION_ID);
                                document.setTitle("Accepted title");
                                document.setBodyMarkdown("Accepted body");
                                document.setContentHash("accepted-hash");
                                document.setOutlineUpdatedAt(T2);
                                document.setLastMaterializedAt(T2);
                            },
                            attempt);
                    throw new IllegalStateException("The event transaction has not run yet");
                }))
                .isInstanceOf(IllegalStateException.class);
        OutlineDocument committed = documentById(DOC_ONE);
        long mirrorVersion = committed.getVersion();
        assertNoDocumentEvent(committed);

        StoredEventHandling.dispatch(
                inbox,
                delivery,
                1,
                RECEIVED_AT,
                attempt -> syncService.refreshDocument(grant(), "documents.update", DOC_ONE, docOneNotice(), attempt));
        assertThat(observeUpdate(grant(), OutlineDocumentSnapshot.of(committed)))
                .isTrue();
        long itemId = Objects.requireNonNull(committed.getItemId());
        assertThat(committed.getTitle()).isEqualTo("Accepted title");
        assertThat(committed.getArchivedAt()).isNull();
        assertThat(committed.getCreatedBySubject()).isNull();
        var version = OutlineDocumentSnapshot.of(committed).itemVersion("accepted-hash");
        var event = itemEvents
                .findByWorkspaceIdAndItemIdAndNameAndItemVersionAndPartTypeAndPartKey(
                        workspaceId, itemId, EventType.NEW_VERSION.wire(), version.value(), null, null)
                .orElseThrow();
        assertThat(event.getOccurredAt()).isEqualTo(T2);
        assertThat(documentById(DOC_ONE).getVersion()).isEqualTo(mirrorVersion);
        assertThat(itemEvents.findByIdAndWorkspaceId(event.getId(), workspaceId))
                .isPresent();
        verify(outlineApiClient, never()).text(any(), eq(Part.MARKDOWN), eq(DOC_ONE), any());
    }

    @Test
    void shouldRecordOneUpdateWhenReconciliationWroteTheDeliveryVersionFirst() {
        reconcileDocOne(T1, "# Alpha");
        long delivery = leaseUpdate();

        OutlineDocument reconciled = reconcileDocOne(T2, V2_BODY);
        assertThat(reconciled.getOutlineUpdatedAt()).isEqualTo(T2);
        assertThat(reconciled.getContentHash()).isEqualTo(OutlineSyncMapping.sha256Hex(V2_BODY));
        assertNoDocumentEvent(reconciled);
        clearInvocations(outlineApiClient);

        Consumer<EventSteps> refresh =
                attempt -> syncService.refreshDocument(grant(), "documents.update", DOC_ONE, docOneNotice(), attempt);
        StoredEventHandling.dispatch(inbox, delivery, 1, RECEIVED_AT, refresh);
        StoredEventHandling.dispatch(inbox, delivery, 1, RECEIVED_AT, refresh);

        assertThat(observeUpdate(grant(), OutlineDocumentSnapshot.of(reconciled)))
                .isTrue();
        var event = docOneV2Event(reconciled);
        assertThat(event.getOccurredAt()).isEqualTo(T2);
        assertOnlyUpdate(event);
        assertDocumentUntouched(reconciled);
    }

    @Test
    void shouldKeepTheOriginalUpdateWhenTheWebhookWroteTheDeliveryVersionFirst() {
        reconcileDocOne(T1, "# Alpha");
        when(outlineApiClient.text(any(), eq(Part.DOCUMENT), eq(DOC_ONE), any()))
                .thenReturn(OutlineClientModels.info(docOneUpdate()));
        when(outlineApiClient.text(any(), eq(Part.MARKDOWN), eq(DOC_ONE), any()))
                .thenReturn(new Text(V2_BODY));
        Consumer<EventSteps> refresh =
                attempt -> syncService.refreshDocument(grant(), "documents.update", DOC_ONE, docOneNotice(), attempt);
        long first = leaseUpdate();
        StoredEventHandling.dispatch(inbox, first, 1, RECEIVED_AT, refresh);
        // One scope holds one leased event at a time, so end the first as the consumer does.
        eventJdbc.update(
                "UPDATE provider_event SET state='DONE', leased_until=NULL, ended_at=clock_timestamp() WHERE workspace_id=? AND id=?",
                workspaceId,
                first);
        OutlineDocument updated = documentById(DOC_ONE);
        assertThat(observeUpdate(grant(), OutlineDocumentSnapshot.of(updated))).isTrue();
        var original = docOneV2Event(updated);

        clearInvocations(outlineApiClient);
        stubCollection(List.of(DOC_ONE), T2, T2);
        syncService.syncWorkspace(grant(), EventSteps.untracked());
        // A separate delivery exercises the item-version key even though it has no committed inbox steps.
        StoredEventHandling.dispatch(inbox, leaseUpdate(), 1, RECEIVED_AT.plusSeconds(1), refresh);

        assertThat(observeUpdate(grant(), OutlineDocumentSnapshot.of(updated))).isTrue();
        var event = docOneV2Event(updated);
        assertThat(event.getId()).isEqualTo(original.getId());
        assertThat(event.getOccurredAt()).isEqualTo(original.getOccurredAt());
        assertOnlyUpdate(event);
        assertDocumentUntouched(updated);
    }

    @Test
    void shouldSkipAnUpdateWhenReconciliationAlreadyWroteANewerVersion() {
        reconcileDocOne(T1, "# Alpha");
        long delivery = leaseUpdate();
        OutlineDocument reconciled = reconcileDocOne(T3, "# Alpha v3");
        assertThat(reconciled.getOutlineUpdatedAt()).isEqualTo(T3);
        clearInvocations(outlineApiClient);

        Consumer<EventSteps> refresh =
                attempt -> syncService.refreshDocument(grant(), "documents.update", DOC_ONE, docOneNotice(), attempt);
        StoredEventHandling.dispatch(inbox, delivery, 1, RECEIVED_AT, refresh);
        StoredEventHandling.dispatch(inbox, delivery, 1, RECEIVED_AT, refresh);

        assertNoDocumentEvent(reconciled);
        assertDocumentUntouched(reconciled);
    }

    @Test
    void shouldSkipAnUpdateForAReconciledVersionWhenItsCollectionIsPaused() {
        long delivery = leaseUpdate();
        OutlineDocument reconciled = reconcileDocOne(T2, V2_BODY);
        OutlineCollection collection = onlyCollection();
        collection.setState(MirrorState.PAUSED);
        databaseTestUtils.saveInWorkspace(workspaceId, collectionRepository, collection);
        clearInvocations(outlineApiClient);

        StoredEventHandling.dispatch(
                inbox,
                delivery,
                1,
                RECEIVED_AT,
                attempt -> syncService.refreshDocument(grant(), "documents.update", DOC_ONE, docOneNotice(), attempt));

        assertNoDocumentEvent(reconciled);
        assertDocumentUntouched(reconciled);
    }

    @Test
    void shouldRecordNoUpdateWhenAnUndatedDeleteConfirmsTheReconciledVersion() {
        OutlineDocument reconciled = reconcileDocOne(T2, V2_BODY);
        clearInvocations(outlineApiClient);
        when(outlineApiClient.text(any(), eq(Part.DOCUMENT), eq(DOC_ONE), any()))
                .thenReturn(OutlineClientModels.info(docOneUpdate()));
        long delivery = StoredEventHandling.leased(eventStore, eventJdbc, workspaceId, "outline.sub.documents~delete");

        StoredEventHandling.dispatch(
                inbox,
                delivery,
                1,
                RECEIVED_AT,
                attempt -> syncService.refreshDocument(grant(), "documents.delete", DOC_ONE, UNDATED, attempt));

        verify(outlineApiClient).text(any(), eq(Part.DOCUMENT), eq(DOC_ONE), any());
        assertNoDocumentEvent(reconciled);
        assertDocumentUntouched(reconciled);
    }

    private boolean observeUpdate(Access grant, OutlineDocumentSnapshot snapshot) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            if (!connectionLocks.share(workspaceId, ConnectionFencingToken.from(grant.grant()))) return false;
            var id = documentRepository
                    .selected(workspaceId, grant.connectionId(), snapshot.id())
                    .orElseThrow();
            var ref = new ItemRef(workspaceId, id, DocumentEvents.DOCUMENT, grant.connectionId());
            var revision = snapshot.outlineRevision();
            events.publishEvent(new ProviderOccasion(
                    ref,
                    EventType.NEW_VERSION,
                    revision == null ? null : new ProviderVersion(revision.toString()),
                    T2,
                    FoundBy.WEBHOOK,
                    null,
                    null,
                    null));
            return true;
        }));
    }

    private long leaseUpdate() {
        return StoredEventHandling.leased(eventStore, eventJdbc, workspaceId, "outline.sub.documents~update");
    }

    private OutlineDocument reconcileDocOne(Instant updatedAt, String body) {
        stubCollection(List.of(DOC_ONE), updatedAt, updatedAt);
        when(outlineApiClient.text(any(), eq(Part.MARKDOWN), eq(DOC_ONE), any()))
                .thenReturn(new Text(body));
        syncService.syncWorkspace(grant(), EventSteps.untracked());
        return documentById(DOC_ONE);
    }

    private static final OutlineDocumentNotice UNDATED = new OutlineDocumentNotice(null, null, null);

    /** What the inbox keeps of the delivery about {@link #docOneUpdate()}. */
    private static OutlineDocumentNotice docOneNotice() {
        return new OutlineDocumentNotice(COLLECTION_ID, T2, null);
    }

    private static OutlineDocumentModel docOneUpdate() {
        return OutlineClientModels.document(
                DOC_ONE,
                "/doc/" + DOC_ONE,
                DOC_ONE.toUpperCase(Locale.ROOT),
                T0,
                T2,
                DOC_ONE,
                null,
                COLLECTION_ID,
                AUTHOR,
                AUTHOR,
                List.of("user-1", "user-2"),
                null);
    }

    private ItemEvent docOneV2Event(OutlineDocument document) {
        long itemId = Objects.requireNonNull(document.getItemId());
        assertThat(document.getTitle()).isEqualTo(DOC_ONE.toUpperCase(Locale.ROOT));
        assertThat(document.getCreatedBySubject()).isEqualTo("user-1");
        assertThat(document.getArchivedAt()).isNull();
        var version = OutlineDocumentSnapshot.of(document).itemVersion(OutlineSyncMapping.sha256Hex(V2_BODY));
        return itemEvents
                .findByWorkspaceIdAndItemIdAndNameAndItemVersionAndPartTypeAndPartKey(
                        workspaceId, itemId, EventType.NEW_VERSION.wire(), version.value(), null, null)
                .orElseThrow();
    }

    private void assertOnlyUpdate(ItemEvent event) {
        assertThat(eventJdbc.queryForList(
                        "SELECT id FROM item_event WHERE workspace_id = ? AND item_id = ? AND name = ?",
                        UUID.class,
                        workspaceId,
                        event.getItemId(),
                        EventType.NEW_VERSION.wire()))
                .containsExactly(event.getId());
    }

    private void assertNoDocumentEvent(OutlineDocument document) {
        // The mirror already selected the item. Only the verified delivery can record the event.
        assertThat(eventJdbc.queryForList(
                        "SELECT id FROM item_event WHERE workspace_id = ? AND item_id = ?",
                        UUID.class,
                        workspaceId,
                        Objects.requireNonNull(document.getItemId())))
                .isEmpty();
    }

    private void assertDocumentUntouched(OutlineDocument document) {
        assertThat(documentById(DOC_ONE).getVersion()).isEqualTo(document.getVersion());
        verify(outlineApiClient, never()).text(any(), eq(Part.MARKDOWN), eq(DOC_ONE), any());
    }

    @Test
    void shouldRetryAnUnfinishedArchiveAfterTwoOptimisticConflicts() {
        mirrorWriter.upsertDocument(
                grant(),
                DOC_ONE,
                T1,
                document -> {
                    document.setCollectionId(COLLECTION_ID);
                    document.setTitle("Archive me");
                    document.setBodyMarkdown("Body");
                    document.setContentHash("archive-hash");
                    document.setOutlineRevision(1L);
                    document.setOutlineUpdatedAt(T1);
                },
                EventSteps.untracked());
        long delivery = StoredEventHandling.leased(eventStore, eventJdbc, workspaceId, "outline.sub.documents~update");
        assertThatThrownBy(() -> StoredEventHandling.dispatch(
                        inbox,
                        delivery,
                        1,
                        Instant.now(),
                        attempt -> mirrorWriter.updateDocument(
                                grant(),
                                DOC_ONE,
                                null,
                                document -> {
                                    throw new ObjectOptimisticLockingFailureException(
                                            OutlineDocument.class, document.getId());
                                },
                                attempt)))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        var live = documentById(DOC_ONE);
        assertThat(live.getArchivedAt()).isNull();
        assertThat(searchFinds(live, "Body")).isTrue();

        var archivedNotice = new OutlineDocumentNotice(COLLECTION_ID, T2, T2);
        StoredEventHandling.dispatch(
                inbox,
                delivery,
                1,
                Instant.now(),
                attempt -> syncService.refreshDocument(grant(), "documents.archive", DOC_ONE, archivedNotice, attempt));
        var archived = documentById(DOC_ONE);
        assertThat(archived.getArchivedAt()).isEqualTo(T2);
        long itemId = Objects.requireNonNull(archived.getItemId());
        assertThat(archived.getTitle()).isEqualTo("Archive me");
        assertThat(searchFinds(archived, "Body")).isFalse();
        assertThat(archived.getCreatedBySubject()).isNull();
        var version = OutlineDocumentSnapshot.of(archived).itemVersion("archive-hash");
        assertThat(itemEvents.findByWorkspaceIdAndItemIdAndNameAndItemVersionAndPartTypeAndPartKey(
                        workspaceId, itemId, EventType.ARCHIVED.wire(), version.value(), null, null))
                .isPresent();
    }

    private boolean searchFinds(OutlineDocument document, String word) {
        return Boolean.TRUE.equals(
                eventJdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM item_connection WHERE workspace_id = ? AND item_id = ?
                  AND words @@ plainto_tsquery('simple', ?))
                """, Boolean.class, workspaceId, document.getItemId(), word));
    }

    @Test
    void shouldNotRecreateADocumentErasedAfterItsInboxStepCommitted() {
        long delivery = StoredEventHandling.leased(eventStore, eventJdbc, workspaceId, "outline.sub.documents~update");
        assertThatThrownBy(() -> StoredEventHandling.dispatch(inbox, delivery, 1, Instant.now(), attempt -> {
                    mirrorWriter.upsertDocument(
                            grant(),
                            DOC_ONE,
                            null,
                            document -> {
                                document.setCollectionId(COLLECTION_ID);
                                document.setTitle("A document later erased");
                            },
                            attempt);
                    throw new IllegalStateException("The delivery has not completed");
                }))
                .isInstanceOf(IllegalStateException.class);
        transactions.executeWithoutResult(
                status -> documentErasure.eraseCollection(workspaceId, connectionId, COLLECTION_ID));

        StoredEventHandling.dispatch(
                inbox,
                delivery,
                1,
                Instant.now(),
                attempt -> assertThat(mirrorWriter.upsertDocument(
                                grant(),
                                DOC_ONE,
                                null,
                                document -> {
                                    throw new AssertionError("The committed step must not apply its mutation again");
                                },
                                attempt))
                        .isNull());
        assertThat(documentRepository.findSnapshotByDocumentId(workspaceId, connectionId, DOC_ONE))
                .isEmpty();
    }

    /**
     * G2: a removal that already locked and erased the collection's documents holds its registration. A sync write of a
     * new document of that collection waits for it, then finds no registration and writes nothing. Before, the write
     * committed beside the removal and left a row that no reconcile visits.
     */
    @Test
    void shouldWriteNoDocumentIntoACollectionThatARunningRemovalErases() throws Exception {
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        CompletableFuture<Void> removal =
                CompletableFuture.runAsync(OrganizationJobs.capture(() -> transactions.executeWithoutResult(status -> {
                    long registration = collectionRepository
                            .lockForRemoval(workspaceId, connectionId, COLLECTION_ID)
                            .orElseThrow();
                    documentErasure.eraseCollection(workspaceId, connectionId, COLLECTION_ID);
                    collectionRepository.deleteById(registration);
                    collectionRepository.flush();
                    held.countDown();
                    await(release);
                })));
        await(held);
        var write = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(
                () -> Optional.ofNullable(mirrorWriter.upsertDocument(
                        grant(),
                        DOC_TWO,
                        T1,
                        document -> {
                            document.setCollectionId(COLLECTION_ID);
                            document.setTitle("Written during the removal");
                        },
                        EventSteps.untracked()))));
        try {
            awaitRowLockWait("FOR SHARE", "outline.collection", write);
        } finally {
            release.countDown();
        }
        removal.get(30, TimeUnit.SECONDS);

        assertThat(write.get(30, TimeUnit.SECONDS)).isEmpty();
        assertThat(documentRepository.findSnapshotByDocumentId(workspaceId, connectionId, DOC_TWO))
                .isEmpty();
    }

    /**
     * With an existing item, withdrawal also holds the connection. A writer must skip that lock before flushing the
     * document. Once withdrawal commits, retrying the same update must not recreate it.
     */
    @Test
    void shouldSkipAnExistingDocumentOfACollectionThatARunningRemovalErases() throws Exception {
        var queued = grant();
        mirrorWriter.upsertDocument(
                queued,
                DOC_ONE,
                T1,
                document -> {
                    document.setCollectionId(COLLECTION_ID);
                    document.setTitle("Mirrored before the removal");
                    document.setOutlineUpdatedAt(T1);
                },
                EventSteps.untracked());
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        CompletableFuture<Void> removal =
                CompletableFuture.runAsync(OrganizationJobs.capture(() -> transactions.executeWithoutResult(status -> {
                    long registration = collectionRepository
                            .lockForRemoval(workspaceId, connectionId, COLLECTION_ID)
                            .orElseThrow();
                    documentErasure.eraseCollection(workspaceId, connectionId, COLLECTION_ID);
                    collectionRepository.deleteById(registration);
                    collectionRepository.flush();
                    held.countDown();
                    await(release);
                })));
        await(held);
        var attempts = new AtomicInteger();
        Consumer<OutlineDocument> edit = document -> {
            attempts.incrementAndGet();
            document.setCollectionId(COLLECTION_ID);
            document.setTitle("Changed during the removal");
            document.setOutlineUpdatedAt(T2);
        };
        try {
            var write = CompletableFuture.runAsync(OrganizationJobs.capture(
                    () -> mirrorWriter.upsertDocument(queued, DOC_ONE, T2, edit, EventSteps.untracked())));
            assertThatThrownBy(() -> write.get(5, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(ObjectOptimisticLockingFailureException.class);
            assertThat(attempts.get()).isEqualTo(2);
        } finally {
            release.countDown();
        }
        removal.get(30, TimeUnit.SECONDS);

        assertThat(mirrorWriter.upsertDocument(queued, DOC_ONE, T2, edit, EventSteps.untracked()))
                .isNull();
        assertThat(documentRepository.findSnapshotByDocumentId(workspaceId, connectionId, DOC_ONE))
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepACollectionRegisteredAfterTheSweepReadIt(boolean retry) {
        var original = onlyCollection();
        original.setState(MirrorState.DELETED);
        databaseTestUtils.saveInWorkspace(workspaceId, collectionRepository, original);
        var steps = mock(EventSteps.class);
        // The sweep has read the mark. Let another transaction register the same collection before the write.
        when(steps.claim(any()))
                .thenAnswer(call -> {
                    CompletableFuture.runAsync(
                                    OrganizationJobs.capture(this::replaceCollection), Thread::startVirtualThread)
                            .get(30, TimeUnit.SECONDS);
                    if (retry)
                        throw new ObjectOptimisticLockingFailureException(OutlineCollection.class, original.getId());
                    return true;
                })
                .thenReturn(true);

        new OutlineDeletionSweep(outlineApiClient, collectionRepository, retention)
                .clearDeletedCollections(grant(), OutlineContent.Mode.JOB, Set.of(COLLECTION_ID), steps);

        var current = onlyCollection();
        assertThat(current.getId()).isNotEqualTo(original.getId());
        assertThat(current.getState()).isEqualTo(MirrorState.ENABLED);
        assertThat(documentById(DOC_ONE).getBodyMarkdown()).isEqualTo("new body");
        verify(steps, times(retry ? 2 : 1)).claim(any());
    }

    private void replaceCollection() {
        transactions.executeWithoutResult(status -> {
            long registration = collectionRepository
                    .lockForRemoval(workspaceId, connectionId, COLLECTION_ID)
                    .orElseThrow();
            documentErasure.eraseCollection(workspaceId, connectionId, COLLECTION_ID);
            collectionRepository.deleteById(registration);
            collectionRepository.flush();
        });
        registerCollection();
        saveBody(connectionId, COLLECTION_ID, "new body");
    }

    @Test
    void shouldHoldTheDeletedRegistrationUntilCleanupCommitsAndLeaveItsReplacementAlone() throws Exception {
        var queued = new Cleanup(grant(), onlyCollection());
        saveBody(connectionId, COLLECTION_ID, "old body");
        assertThat(mirrorWriter.markCollectionDeleted(queued, EventSteps.untracked()))
                .isTrue();
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var step = mock(EventSteps.class);
        when(step.claim(any())).thenAnswer(call -> {
            held.countDown();
            await(release);
            return true;
        });
        var cleanup = CompletableFuture.runAsync(OrganizationJobs.capture(() -> mirrorWriter.endEvents(queued, step)));
        try {
            await(held);
            // The removal must take this lock before it can delete the registration and let another one use its ID.
            transactions.executeWithoutResult(status -> {
                owners.ofWorkspaceJob(workspaceId);
                assertThat(eventJdbc.queryForList(
                                "SELECT id FROM outline.collection WHERE workspace_id=? AND connection_id=? AND"
                                        + " collection_id=? FOR UPDATE SKIP LOCKED",
                                Long.class,
                                workspaceId,
                                connectionId,
                                COLLECTION_ID))
                        .isEmpty();
            });
        } finally {
            release.countDown();
            cleanup.get(30, TimeUnit.SECONDS);
        }
        assertThat(documentById(DOC_ONE).isDeleted()).isTrue();
        replaceCollection();

        var later = mock(EventSteps.class);
        mirrorWriter.endEvents(queued, later);
        var replacement = onlyCollection();
        replacement.setState(MirrorState.DELETED);
        databaseTestUtils.saveInWorkspace(workspaceId, collectionRepository, replacement);
        mirrorWriter.endEvents(queued, later);

        verifyNoInteractions(later);
        assertThat(documentById(DOC_ONE).getBodyMarkdown()).isEqualTo("new body");
    }

    /** A document of a collection that is not registered is not mirrored. */
    @Test
    void shouldWriteNoDocumentOfAnUnregisteredCollection() {
        assertThat(mirrorWriter.upsertDocument(
                        grant(),
                        DOC_TWO,
                        T1,
                        document -> {
                            document.setCollectionId("col-unregistered");
                            document.setTitle("Not mirrored");
                        },
                        EventSteps.untracked()))
                .isNull();
        assertThat(documentRepository.findSnapshotByDocumentId(workspaceId, connectionId, DOC_TWO))
                .isEmpty();
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) throw new IllegalStateException("The latch timed out");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    /** Waits until a backend waits on a row lock in a statement that has both texts. */
    private void awaitRowLockWait(String lock, String table, CompletableFuture<?> pending) {
        Awaitility.await()
                .atMost(Duration.ofSeconds(30))
                .failFast("The writer finished before waiting for its lock", () -> {
                    if (pending.isCompletedExceptionally()) pending.join();
                    return pending.isDone();
                })
                .until(() -> Objects.requireNonNullElse(
                                eventJdbc.queryForObject(
                                        "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database()"
                                                + " AND wait_event_type = 'Lock' AND query LIKE ? AND query LIKE ?",
                                        Integer.class,
                                        "%" + lock + "%",
                                        "%" + table + "%"),
                                0)
                        > 0);
    }

    private void stubCollection(List<String> docIds, Instant docOneUpdatedAt, Instant docTwoUpdatedAt) {
        List<OutlineNavigationNode> tree = docIds.stream()
                .map(id -> OutlineClientModels.node(id, id.toUpperCase(Locale.ROOT), "/doc/" + id, List.of()))
                .toList();
        when(outlineApiClient.text(any(), eq(Part.TREE), eq(COLLECTION_ID), any()))
                .thenReturn(new Text(JsonMapper.shared().writeValueAsString(tree)));

        when(outlineApiClient.text(any(), eq(Part.DOCUMENTS), eq(COLLECTION_ID), any()))
                .thenReturn(OutlineClientModels.listing(metas(docIds, docOneUpdatedAt, docTwoUpdatedAt)));
    }

    private static List<OutlineDocumentModel> metas(
            List<String> docIds, Instant docOneUpdatedAt, Instant docTwoUpdatedAt) {
        return docIds.stream()
                .map(id -> OutlineClientModels.document(
                        id,
                        "/doc/" + id,
                        id,
                        T0,
                        id.equals(DOC_ONE) ? docOneUpdatedAt : docTwoUpdatedAt,
                        id,
                        null,
                        COLLECTION_ID,
                        AUTHOR,
                        AUTHOR,
                        List.of("user-1", "user-2"),
                        null))
                .toList();
    }

    private void stubRevised(List<String> docIds) {
        stubCollection(docIds, T1, T1);
        var revised = metas(docIds, T1, T1).stream()
                .map(document -> OutlineClientModels.atRevision(document, 3))
                .toList();
        when(outlineApiClient.text(any(), eq(Part.DOCUMENTS), eq(COLLECTION_ID), any()))
                .thenReturn(OutlineClientModels.listing(revised));
    }

    @Test
    void initialSync_mirrorsEveryRegisteredDocument_andCompletesTheCollection() {
        stubCollection(List.of(DOC_ONE, DOC_TWO), T1, T2);

        runSync();

        List<OutlineDocument> rows = mirroredRows();
        assertThat(rows).hasSize(2);
        assertThat(rows).allSatisfy(r -> {
            assertThat(r.getBodyMarkdown()).isNotBlank();
            assertThat(r.getContentHash()).isNotBlank();
            assertThat(r.isDeleted()).isFalse();
            assertThat(r.getCollectionId()).isEqualTo(COLLECTION_ID);
            assertThat(r.getCreatedBySubject()).isEqualTo("user-1");
            assertThat(r.getCreatedByName()).isEqualTo("Ada Lovelace");
            // Research-fitness columns land through the whole wire→JPA→Postgres path (jsonb included).
            assertThat(r.getOutlineCreatedAt()).isEqualTo(T0);
            assertThat(r.getCollaboratorSubjects()).containsExactlyInAnyOrder("user-1", "user-2");
        });
        verify(outlineApiClient, times(1)).text(any(), eq(Part.MARKDOWN), eq(DOC_ONE), any());
        verify(outlineApiClient, times(1)).text(any(), eq(Part.MARKDOWN), eq(DOC_TWO), any());

        OutlineCollection collection = onlyCollection();
        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
        assertThat(collection.getDocumentsSyncedAt()).isNotNull();
        assertThat(collection.getLastSyncError()).isNull();
        assertThat(collection.getName()).isEqualTo("Design");
        assertThat(collection.getUrlId()).isEqualTo("col1");
        assertThat(collection.getDescription()).isEqualTo("Design docs");
        assertThat(collection.getDocumentsUpstream()).isEqualTo(2);
        assertThat(collection.getExportsSkippedForBudget()).isZero();
    }

    /** A list that Outline always refuses, such as one over the page limit, must neither stop nor repeat the job. */
    @Test
    void shouldReadTheListsOfEveryDocumentInOneJobWhenSomeAlwaysFail() {
        var ids = IntStream.range(0, 40).mapToObj("doc-%02d"::formatted).toList();
        var refused = ids.subList(0, 16);
        stubRevised(ids);
        var asked = new HashMap<String, Integer>();
        when(outlineApiClient.comments(any(), anyString(), any())).thenAnswer(call -> {
            String id = call.getArgument(1);
            asked.merge(id, 1, Integer::sum);
            return refused.contains(id) ? Optional.empty() : Optional.of(List.of());
        });
        when(outlineApiClient.revisions(any(), anyString(), any())).thenReturn(Optional.of(List.of()));

        runSync();

        assertThat(asked).containsOnlyKeys(ids);
        assertThat(asked.values()).containsOnly(1);
        assertThat(ids)
                .allSatisfy(
                        id -> assertThat(wholeLists(id).comments()).as(id).isEqualTo(refused.contains(id) ? null : 0L));
        assertThat(listsWait())
                .as("a refused list waits before it is asked again")
                .isFalse();

        eventJdbc.update(
                "UPDATE outline.document SET activity_tried_at=activity_tried_at-INTERVAL '2 hours' WHERE workspace_id=?",
                workspaceId);
        assertThat(listsWait()).isTrue();
    }

    @Test
    void shouldContinueAfterALimitWithTheOpenedDocumentBeforeTheOthers() {
        var ids = IntStream.range(0, 200).mapToObj("doc-%03d"::formatted).toList();
        String limited = ids.get(100);
        String opened = ids.getLast();
        stubRevised(ids);
        var asked = new ArrayList<String>();
        when(outlineApiClient.comments(any(), anyString(), any())).thenReturn(Optional.of(List.of()));
        when(outlineApiClient.revisions(any(), anyString(), any())).thenAnswer(call -> {
            String id = call.getArgument(1);
            asked.add(id);
            if (id.equals(limited) && asked.indexOf(id) == asked.size() - 1)
                throw new ThrottleException(Instant.now().plusSeconds(600));
            return Optional.of(List.of());
        });

        runSync();

        int first = asked.size();
        assertThat(asked).endsWith(limited).doesNotHaveDuplicates().doesNotContain(opened);
        assertThat(wholeLists(asked.getFirst())).isEqualTo(new Stored(0L, 0L));
        assertThat(wholeLists(limited)).isEqualTo(new Stored(null, null));
        assertThat(listsWait()).isTrue();

        events.publishEvent(new OutlineDocumentOpened(
                workspaceId, connectionId, documentById(opened).getId()));

        assertThat(asked.subList(first, first + 2)).containsExactlyInAnyOrder(limited, opened);
        assertThat(asked).hasSize(ids.size() + 1).containsAll(ids);
        assertThat(ids).allSatisfy(id -> assertThat(wholeLists(id)).as(id).isEqualTo(new Stored(0L, 0L)));
        assertThat(listsWait()).isFalse();

        events.publishEvent(new OutlineDocumentOpened(
                workspaceId, connectionId, documentById(opened).getId()));
        assertThat(asked).as("whole lists are not asked for again").hasSize(ids.size() + 1);
    }

    private boolean listsWait() {
        return outline.sync().sourcesWait(new Receiver(workspaceId, connectionId));
    }

    @Test
    void shouldKnowThatTheCommentsAreNotWholeAfterAChangeOrANewListingWithoutTheirList() {
        stubRevised(List.of(DOC_ONE));
        when(outlineApiClient.comments(any(), eq(DOC_ONE), any())).thenReturn(Optional.of(List.of()));
        when(outlineApiClient.revisions(any(), eq(DOC_ONE), any())).thenReturn(Optional.of(List.of()));
        runSync();
        assertThat(wholeLists(DOC_ONE)).isEqualTo(new Stored(0L, 0L));

        when(outlineApiClient.comments(any(), eq(DOC_ONE), any())).thenReturn(Optional.empty());
        runSync();
        assertThat(wholeLists(DOC_ONE)).as("a refused repetition").isEqualTo(new Stored(0L, 0L));
        syncService.refreshComments(grant(), DOC_ONE, EventSteps.untracked());
        assertThat(wholeLists(DOC_ONE)).as("a comment that was not stored").isEqualTo(new Stored(null, 0L));

        when(outlineApiClient.comments(any(), eq(DOC_ONE), any())).thenReturn(Optional.of(List.of()));
        runSync();
        assertThat(wholeLists(DOC_ONE)).isEqualTo(new Stored(0L, 0L));
        when(outlineApiClient.comments(any(), eq(DOC_ONE), any())).thenReturn(Optional.empty());
        when(outlineApiClient.revisions(any(), eq(DOC_ONE), any())).thenReturn(Optional.empty());
        syncService.refreshAccess(grant(), EventSteps.untracked());
        assertThat(wholeLists(DOC_ONE)).as("a new listing").isEqualTo(new Stored(null, null));
    }

    private Stored wholeLists(String documentId) {
        var row = documentById(documentId);
        var read = new Occurrence(
                Objects.requireNonNull(row.getItemId()),
                row.getId(),
                row.getVersion(),
                0,
                Objects.requireNonNull(row.getOutlineRevision()),
                T0,
                null,
                null,
                T0,
                "PUBLISHED",
                null,
                null,
                "");
        return work.stored(workspaceId, connectionId, read).orElseThrow();
    }

    private List<SyncJob> jobs() {
        return syncJobRepository
                .findByConnectionIdAndWorkspaceId(connectionId, workspaceId, Pageable.unpaged())
                .getContent();
    }

    @Test
    void shouldStoreNoDocumentForAServerThatLostItsJob() {
        stubCollection(List.of(DOC_ONE), T1, T1);
        when(outlineApiClient.text(any(), eq(Part.MARKDOWN), eq(DOC_ONE), any()))
                .thenAnswer(call -> {
                    eventJdbc.update(
                            "UPDATE sync_job SET held_by = gen_random_uuid() WHERE workspace_id = ?", workspaceId);
                    return new Text("# Late");
                });

        runSync();

        assertThat(mirroredRows()).isEmpty();
        assertThat(onlyCollection().getSyncStatus()).isEqualTo(SyncStatus.PENDING);
        assertThat(jobs())
                .singleElement()
                .satisfies(job -> assertThat(job.getStatus()).isEqualTo(SyncJobStatus.RUNNING));
    }

    @Test
    void shouldReadACollectionThatWasRegisteredDuringTheJobRightAfterIt() {
        var added = new AtomicBoolean();
        when(outlineApiClient.text(any(), eq(Part.DOCUMENTS), eq(COLLECTION_ID), any()))
                .thenAnswer(call -> {
                    if (added.compareAndSet(false, true)) {
                        registerSecondCollection();
                        syncRuns.sourceAdded(source());
                    }
                    return new OutlineContent.Listing(List.of());
                });

        runSync();

        assertThat(collectionRepository.findByWorkspaceIdOrderByCreatedAtAsc(workspaceId))
                .hasSize(2)
                .allSatisfy(row -> assertThat(row.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE));
        verify(outlineApiClient, times(1)).text(any(), eq(Part.DOCUMENTS), eq(COLLECTION_ID), any());
    }

    @Test
    void shouldReadACollectionWhoseReadFailedOnlyInAJobThatAnotherCauseStarts() {
        assertThat(outline.sync().sourcesWait(new Receiver(workspaceId, connectionId)))
                .isTrue();
        when(outlineApiClient.text(any(), eq(Part.DOCUMENTS), eq(COLLECTION_ID), any()))
                .thenReturn(new Failed("Outline /api/documents.list failed (HTTP 500)", true));

        runSync();

        assertThat(onlyCollection().getSyncStatus()).isEqualTo(SyncStatus.PENDING);
        assertThat(outline.sync().sourcesWait(new Receiver(workspaceId, connectionId)))
                .isFalse();

        doReturn(new OutlineContent.Listing(List.of()))
                .when(outlineApiClient)
                .text(any(), eq(Part.DOCUMENTS), eq(COLLECTION_ID), any());
        registerSecondCollection();
        syncRuns.sourceAdded(source());

        assertThat(collectionRepository.findByWorkspaceIdOrderByCreatedAtAsc(workspaceId))
                .hasSize(2)
                .allSatisfy(row -> assertThat(row.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE));
    }

    private void registerSecondCollection() {
        var second = new OutlineCollection();
        second.setWorkspaceId(workspaceId);
        second.setConnectionId(connectionId);
        second.setCollectionId("col-2");
        second.setState(MirrorState.ENABLED);
        second.setSyncStatus(SyncStatus.PENDING);
        databaseTestUtils.saveInWorkspace(workspaceId, collectionRepository, second);
        when(outlineApiClient.catalog(any(), any(OutlineContent.CatalogMode.class)))
                .thenReturn(new Entries(List.of(
                        new Entry(COLLECTION_ID, SERVER_URL, "Design", "col1", null, null, null, null, null, null),
                        new Entry("col-2", SERVER_URL, "Plans", "col2", null, null, null, null, null, null))));
    }

    @Test
    void shouldReadACollectionWhileGitHubSuspendsTheApp() {
        var github = new Connection(workspaceId, IntegrationKind.GITHUB, new GitHubAppConfig(System.nanoTime(), null));
        ConnectionFixtures.reachState(github, ConnectionState.ACTIVE);
        long githubId =
                Objects.requireNonNull(connectionRepository.saveAndFlush(github).getId());
        problems.report(githubId, workspaceId, ConnectionProblemType.PROVIDER_SUSPENDED, false);
        stubCollection(List.of(DOC_ONE, DOC_TWO), T1, T2);

        runSync();

        assertThat(mirroredRows()).hasSize(2);
        assertThat(onlyCollection().getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void importingAnAuthorDoesNotMakeThemAWorkspaceMember(boolean disabled) {
        long provider = providers.resolveServerId("OUTLINE", SERVER_URL);
        var author = (HumanAccount.Ensured)
                people.ensureHuman(PersonIdentity.of(provider, "user-1", "team-1"), "Ada Lovelace");
        if (disabled)
            eventJdbc.update("UPDATE identity SET disabled_at = now() WHERE account_id = ?", author.accountId());
        stubCollection(List.of(DOC_ONE, DOC_TWO), T1, T2);

        runSync();

        OutlineDocument first = documentById(DOC_ONE);
        assertThat(first.getBodyMarkdown()).isEqualTo("# Alpha");
        assertThat(first.getCreatedBySubject()).isEqualTo("user-1");
        assertThat(first.getCreatedByName()).isEqualTo("Ada Lovelace");
        assertThat(documentById(DOC_TWO).getBodyMarkdown()).isEqualTo("# Beta");
        assertThat(onlyCollection().getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
        assertThat(eventJdbc.queryForList(
                        "SELECT account_id FROM membership WHERE workspace_id = ? AND account_id = ?",
                        workspaceId,
                        author.accountId()))
                .isEmpty();
    }

    @Test
    void secondSync_reExportsOnlyTheChangedDocument() {
        stubCollection(List.of(DOC_ONE, DOC_TWO), T1, T1);
        runSync();
        clearInvocations(outlineApiClient);

        // doc-2's updatedAt moves; doc-1 stays put.
        stubCollection(List.of(DOC_ONE, DOC_TWO), T1, T2);
        when(outlineApiClient.text(any(), eq(Part.MARKDOWN), eq(DOC_TWO), any()))
                .thenReturn(new Text("# Beta v2"));

        runSync();

        verify(outlineApiClient, never()).text(any(), eq(Part.MARKDOWN), eq(DOC_ONE), any());
        verify(outlineApiClient, times(1)).text(any(), eq(Part.MARKDOWN), eq(DOC_TWO), any());

        OutlineDocument docTwo = documentById(DOC_TWO);
        assertThat(docTwo.getBodyMarkdown()).isEqualTo("# Beta v2");
    }

    @Test
    void documentRemovedUpstream_isTombstonedWithAuthorsCleared() {
        stubCollection(List.of(DOC_ONE, DOC_TWO), T1, T1);
        runSync();

        // doc-2 vanishes upstream: only doc-1 remains in the tree + metadata.
        stubCollection(List.of(DOC_ONE), T1, T1);
        runSync();

        OutlineDocument docTwo = documentById(DOC_TWO);
        assertThat(docTwo.isDeleted()).isTrue();
        assertThat(docTwo.getDeletedAt()).isNotNull();
        assertThat(docTwo.getBodyMarkdown()).isNull();
        assertThat(docTwo.getContentHash()).isNull();
        assertThat(docTwo.getCreatedBySubject()).isNull();
        assertThat(docTwo.getCreatedByName()).isNull();
        assertThat(docTwo.getUpdatedBySubject()).isNull();
        // The tombstone CHECK (ck_outline_document_tombstone) demands the collaborator list goes too.
        assertThat(docTwo.getCollaboratorSubjects()).isEmpty();

        OutlineDocument docOne = documentById(DOC_ONE);
        assertThat(docOne.isDeleted()).isFalse();
        assertThat(docOne.getBodyMarkdown()).isNotBlank();
    }

    @Test
    void archivedDocument_isNotTombstonedByAbsence_realPostgresRoundTrip() {
        stubCollection(List.of(DOC_ONE, DOC_TWO), T1, T1);
        runSync();
        clearInvocations(outlineApiClient);

        // doc-2 is archived upstream (soft, recoverable): it vanishes from documents.list/collections.documents
        // (Outline's default listing excludes archived docs) but is enumerated separately via
        // listArchivedDocuments — the second per-collection call the reconcile makes.
        stubCollection(List.of(DOC_ONE), T1, T1);
        Instant archivedAt = Instant.parse("2026-03-01T00:00:00Z");
        when(outlineApiClient.text(any(), eq(Part.ARCHIVE), eq(COLLECTION_ID), any()))
                .thenReturn(OutlineClientModels.listing(List.of(OutlineClientModels.document(
                        DOC_TWO,
                        "/doc/" + DOC_TWO,
                        DOC_TWO.toUpperCase(Locale.ROOT),
                        T0,
                        T1,
                        DOC_TWO,
                        null,
                        COLLECTION_ID,
                        AUTHOR,
                        AUTHOR,
                        List.of("user-1"),
                        archivedAt))));

        runSync();

        OutlineDocument docTwo = documentById(DOC_TWO);
        // Archived is not tombstoned: the row survives, with its real content intact — the tombstone CHECK
        // (ck_outline_document_tombstone) is unaffected since deleted_at stays null.
        assertThat(docTwo.isDeleted()).isFalse();
        assertThat(docTwo.getArchivedAt()).isEqualTo(archivedAt);
        assertThat(docTwo.getBodyMarkdown()).isNotBlank();
        // A body was already present from the first sync — the archived-enumeration pass must not re-export it.
        verify(outlineApiClient, never()).text(any(), eq(Part.MARKDOWN), eq(DOC_TWO), any());

        OutlineCollection collection = onlyCollection();
        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
        assertThat(collection.getLastSyncError()).isNull();
    }

    @Test
    void collectionNoLongerVisible_recordsErrorAndKeepsDocuments() {
        stubCollection(List.of(DOC_ONE, DOC_TWO), T1, T1);
        runSync();

        // The token loses the collection: collections.list no longer returns it.
        when(outlineApiClient.catalog(any(), any(OutlineContent.CatalogMode.class)))
                .thenReturn(new Entries(List.of()));
        runSync();

        OutlineCollection collection = onlyCollection();
        assertThat(collection.getLastSyncError()).contains("no longer visible");
        var job = syncJobRepository
                .findFirstByWorkspaceIdAndConnectionIdAndStatusInOrderByFinishedAtDesc(
                        workspaceId, connectionId, SyncJobStatus.TERMINAL)
                .orElseThrow();
        assertThat(job.getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED_WITH_WARNINGS);
        assertThat(job.getErrorSummary()).isNull();
        assertThat(job.getProgress())
                .containsEntry("phase", "collections")
                .containsEntry("currentStep", "Collection is no longer visible to the Outline API key.");
        List<OutlineDocument> rows = mirroredRows();
        assertThat(rows).hasSize(2);
        assertThat(rows).allSatisfy(r -> assertThat(r.isDeleted()).isFalse());
    }

    @Test
    void versionColumn_engagesOptimisticLockingAgainstRealPostgres_andIncrementsOnEveryWrite() {
        // The lost-update the @Version column guards against is a webhook refreshDocument and a mid-flight
        // reconcile upsert (each its own REQUIRES_NEW transaction, unserialized per workspace) both doing a
        // full-column save of the same row. The service's retry-once recovery from that conflict is pinned
        // deterministically by OutlineDocumentSyncServiceTest (mock save throws once then succeeds). Only
        // real Postgres can prove the column is actually wired: the NOT NULL DEFAULT 0 lands, the version
        // increments on every write, and a stale-snapshot save genuinely raises
        // ObjectOptimisticLockingFailureException rather than silently clobbering.
        stubCollection(List.of(DOC_ONE), T1, T1);
        runSync();

        OutlineDocument afterFirstSync = documentById(DOC_ONE);
        assertThat(afterFirstSync.getVersion()).isZero(); // NOT NULL DEFAULT 0 on the fresh insert

        // A real re-export (upstream updatedAt moves) is a full-column save — the version must advance.
        stubCollection(List.of(DOC_ONE), T2, T2);
        when(outlineApiClient.text(any(), eq(Part.MARKDOWN), eq(DOC_ONE), any()))
                .thenReturn(new Text("# Alpha v2"));
        runSync();
        assertThat(documentById(DOC_ONE).getVersion()).isGreaterThan(0L);

        // Two independent detached snapshots at the same version model the two concurrent writers. The
        // first save wins and bumps the version; the second, now stale, must be rejected by the optimistic
        // lock — the exact StaleObjectState the service's saveDocument catches and retries.
        OutlineDocument staleSnapshot = documentById(DOC_ONE);
        OutlineDocument winner = documentById(DOC_ONE);
        assertThat(staleSnapshot.getVersion()).isEqualTo(winner.getVersion());

        winner.setBodyMarkdown("# concurrent winner");
        databaseTestUtils.saveInWorkspace(workspaceId, documentRepository, winner);

        staleSnapshot.setTitle("stale writer's title");
        assertThatThrownBy(() -> databaseTestUtils.saveInWorkspace(workspaceId, documentRepository, staleSnapshot))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        // The winner's write survived; the stale write was rejected, not silently merged.
        assertThat(documentById(DOC_ONE).getBodyMarkdown()).isEqualTo("# concurrent winner");
    }

    @Test
    void shouldPurgeARestoredWorkspaceThatStillHoldsMirroredDocuments() {
        stubCollection(List.of(DOC_ONE, DOC_TWO), T1, T1);
        runSync();
        assertThat(mirroredRows()).hasSize(2);

        assertThat(OrganizationJobs.workspace(workspaceId).call(() -> lifecycle.purgeAgain(workspaceId)))
                .isTrue();

        assertThat(mirroredRows()).isEmpty();
        assertThat(collectionRepository.findByWorkspaceIdOrderByCreatedAtAsc(workspaceId))
                .isEmpty();
        assertThat(workspaceRepository.findById(workspaceId).orElseThrow().getStatus())
                .isEqualTo(Workspace.WorkspaceStatus.PURGED);
    }

    /** Recovery replays the disconnects first, so none of them may stop the purge that follows. */
    @Test
    void shouldPurgeARestoredWorkspaceAfterItsOutlineWasDisconnectedAgain() {
        saveBody(connectionId, COLLECTION_ID, "restored body");

        assertThat(restoredDisconnects.disconnectAgain(workspaceId, connectionId, Instant.now()))
                .isTrue();
        assertThat(OrganizationJobs.workspace(workspaceId).call(() -> lifecycle.purgeAgain(workspaceId)))
                .isTrue();

        assertThat(mirroredRows()).isEmpty();
        assertThat(storedConnection(connectionId).getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(workspaceRepository.findById(workspaceId).orElseThrow().getStatus())
                .isEqualTo(Workspace.WorkspaceStatus.PURGED);
    }

    @Test
    void shouldRejectAnOlderWriteAfterTheMirrorAdvancedDuringProviderPreparation() {
        stubCollection(List.of(DOC_ONE), T2, T2);
        runSync();
        OutlineDocument current = documentById(DOC_ONE);
        String storedBody = current.getBodyMarkdown();
        String storedTitle = current.getTitle();

        mirrorWriter.upsertDocument(
                grant(),
                DOC_ONE,
                T1,
                doc -> {
                    doc.setTitle("Replayed title");
                    doc.setBodyMarkdown("# replayed body");
                    doc.setOutlineUpdatedAt(T1);
                },
                EventSteps.untracked());

        OutlineDocument actual = documentById(DOC_ONE);
        assertThat(actual.getTitle()).isEqualTo(storedTitle);
        assertThat(actual.getBodyMarkdown()).isEqualTo(storedBody);
        assertThat(actual.getOutlineUpdatedAt()).isEqualTo(T2);
    }

    private OutlineCollection onlyCollection() {
        List<OutlineCollection> collections = collectionRepository.findByWorkspaceIdOrderByCreatedAtAsc(workspaceId);
        assertThat(collections).hasSize(1);
        return collections.get(0);
    }

    private OutlineDocument documentById(String documentId) {
        return mirroredRows().stream()
                .filter(d -> d.getDocumentId().equals(documentId))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No mirrored row for " + documentId));
    }

    /** This install's mirrored rows, bodies included — the full-entity read the assertions need. */
    private List<OutlineDocument> mirroredRows() {
        return documentRepository.findByWorkspaceId(workspaceId).stream()
                .filter(d -> d.getConnectionId() == connectionId)
                .toList();
    }

    @Nested
    @UnboundEntryPoint
    class EntryPoints {
        private <T> T fixture(Supplier<T> operation) {
            return fixtureSql
                    .first()
                    .bind()
                    .call(() -> OrganizationJobs.workspace(workspaceId).call(operation::get));
        }

        @ParameterizedTest
        @ValueSource(strings = {"", "  \n", "[]", "null", "42"})
        void shouldHoldUnreadableOutlineContentOnReceiptAndReplay(String content) {
            long delivery = fixture(() -> {
                registerRoute();
                return received("documents.update", DOC_ONE, COLLECTION_ID, T2);
            });
            eventJdbc.update(
                    "UPDATE provider_event SET payload = ? WHERE workspace_id = ? AND id = ?",
                    content.getBytes(StandardCharsets.UTF_8),
                    workspaceId,
                    delivery);

            assertHeldForReplay(delivery);
            assertThat(fixture(() -> eventStore.replay(workspaceId, delivery, 1L)))
                    .isPresent();
            assertHeldForReplay(delivery);
            verifyNoInteractions(outlineApiClient);
        }

        private void assertHeldForReplay(long delivery) {
            assertThat(StoredEventHandling.claimOne(consumer, organizations)).isTrue();
            assertThat(eventJdbc.queryForMap(
                            "SELECT state, error_class FROM provider_event WHERE workspace_id = ? AND id = ?",
                            workspaceId,
                            delivery))
                    .containsEntry("state", "DEAD")
                    .containsEntry("error_class", PayloadParsingException.class.getName());
        }

        @Test
        void shouldApplyAnUpdateWhenTheSubscriptionStillUsesTheDeliveryRoute() {
            long delivery = fixture(() -> {
                registerRoute();
                saveBody(connectionId, COLLECTION_ID, "old body");
                return received("documents.update", DOC_ONE, COLLECTION_ID, T2);
            });
            when(outlineApiClient.text(any(), eq(Part.DOCUMENT), eq(DOC_ONE), any()))
                    .thenReturn(OutlineClientModels.info(docOneUpdate()));
            when(outlineApiClient.text(any(), eq(Part.MARKDOWN), eq(DOC_ONE), any()))
                    .thenReturn(new Text(V2_BODY));

            assertThat(StoredEventHandling.claimOne(consumer, organizations)).isTrue();

            verify(outlineApiClient).text(any(), eq(Part.DOCUMENT), eq(DOC_ONE), any());
            assertThat(fixture(() -> bodyOf(connectionId))).isEqualTo(V2_BODY);
            assertThat(stateAndSize(delivery)).startsWith("DONE");
            assertThat(fixture(() -> activity.findByWorkspaceIdAndConnectionId(workspaceId, connectionId)))
                    .isPresent();
        }

        @ParameterizedTest
        @ValueSource(strings = {"documents.update", "documents.delete"})
        void shouldDropAnEventWhenTheSubscriptionNowUsesAnotherRoute(String event) {
            long delivery = fixture(() -> {
                registerRoute();
                saveBody(connectionId, COLLECTION_ID, "keep this body");
                long id = received(event, DOC_ONE, COLLECTION_ID, T2);
                ConnectionWebhookFixtures.store(
                        transactions,
                        connectionRepository,
                        connectionWebhooks,
                        workspaceId,
                        connectionId,
                        ConnectionWebhookFixtures.subscription("sub", "key/replaced"));
                return id;
            });

            assertThat(StoredEventHandling.claimOne(consumer, organizations)).isTrue();
            assertThat(fixture(() -> activity.findByWorkspaceIdAndConnectionId(workspaceId, connectionId)))
                    .isEmpty();

            assertThat(fixture(() -> bodyOf(connectionId))).isEqualTo("keep this body");
            assertThat(stateAndSize(delivery)).startsWith("DONE");
            verifyNoInteractions(outlineApiClient);
        }

        /** The first server stops while it reads the second collection. */
        @Test
        void shouldContinueTheJobOfAStoppedServerWithTheCollectionsThatItDidNotRead() {
            fixtureSql
                    .first()
                    .bind()
                    .run(() -> OrganizationJobs.workspace(workspaceId)
                            .run(OutlineDocumentSyncIntegrationTest.this::registerSecondCollection));
            var first = new SyncJobService(
                    syncJobRepository, syncRunRepository, syncConnections, syncRequests, transactions);
            var readFirst = new AtomicReference<@Nullable String>();
            when(outlineApiClient.text(any(), eq(Part.DOCUMENTS), any(), any())).thenAnswer(call -> {
                if (!readFirst.compareAndSet(null, call.getArgument(2))) first.stop();
                return new OutlineContent.Listing(List.of());
            });
            fixture(() -> new SyncRuns(
                            first,
                            syncRunRepository,
                            syncJobRepository,
                            syncConnections,
                            syncRequests,
                            transactions,
                            new TaskExecutorAdapter(Runnable::run),
                            SyncTestSchedules.of(syncConnections, Map.of(IntegrationKind.OUTLINE, outline.sync())))
                    .request(fullSync(), null));
            assertThat(fixture(OutlineDocumentSyncIntegrationTest.this::jobs))
                    .singleElement()
                    .satisfies(job -> assertThat(job.getStatus()).isEqualTo(SyncJobStatus.PENDING));
            String readBefore = Objects.requireNonNull(readFirst.get());
            clearInvocations(outlineApiClient);

            syncRuns.tick();

            assertThat(fixture(OutlineDocumentSyncIntegrationTest.this::jobs))
                    .singleElement()
                    .satisfies(job -> assertThat(job.getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED));
            assertThat(fixture(() -> collectionRepository.findByWorkspaceIdOrderByCreatedAtAsc(workspaceId)))
                    .hasSize(2)
                    .allSatisfy(row -> assertThat(row.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE));
            verify(outlineApiClient, never()).text(any(), eq(Part.DOCUMENTS), eq(readBefore), any());
        }
    }
}
