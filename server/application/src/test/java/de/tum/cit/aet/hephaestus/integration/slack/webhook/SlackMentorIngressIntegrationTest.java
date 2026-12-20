package de.tum.cit.aet.hephaestus.integration.slack.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionAudit;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionAuditRepository;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionMetadataQuery;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ProviderEventSubscriptions;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.consumer.EventTraceContext;
import de.tum.cit.aet.hephaestus.integration.core.consumer.ProviderEventIntake;
import de.tum.cit.aet.hephaestus.integration.core.consumer.ProviderEventStore;
import de.tum.cit.aet.hephaestus.integration.core.handler.ProviderEvent;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.integration.core.webhook.ProviderEventReceiver;
import de.tum.cit.aet.hephaestus.integration.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.mentor.spi.Admission;
import de.tum.cit.aet.hephaestus.mentor.spi.Binding;
import de.tum.cit.aet.hephaestus.mentor.spi.IngressEnvelope;
import de.tum.cit.aet.hephaestus.mentor.spi.IngressKind;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorIngress;
import de.tum.cit.aet.hephaestus.mentor.spi.MessageRef;
import de.tum.cit.aet.hephaestus.mentor.spi.Producer;
import de.tum.cit.aet.hephaestus.mentor.spi.ProviderEventKey;
import de.tum.cit.aet.hephaestus.mentor.spi.RequestRef;
import de.tum.cit.aet.hephaestus.mentor.spi.VerifiedActor;
import de.tum.cit.aet.hephaestus.testconfig.ApiWebTestClient;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Signed DMs through the real inbox. The HTTP cases run the application's own intake, whose route is the queue's. The
 * other cases run the real receiver and handoff with the mentor's port stubbed: what it is told, and what the inbox
 * keeps.
 */
@TestPropertySource(
        properties = {
            "hephaestus.integration.slack.enabled=true",
            "hephaestus.integration.slack.signing-secret=test-signing-secret",
        })
class SlackMentorIngressIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String SECRET = "test-signing-secret";
    private static final String TEAM = "TMENTOR";
    private static final String ACTOR = "UASKER";
    private static final String CHANNEL = "DMENTOR";

    @Autowired
    private WebTestClient http;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionMetadataQuery connectionMetadata;

    @Autowired
    private ConnectionAuditRepository audit;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private SlackConversationIdentityResolver identityResolver;

    @Autowired
    private ProviderEventStore store;

    @Autowired
    private ProviderEventIntake intake;

    @Autowired
    private ProviderEventSubscriptions subscriptions;

    @Autowired
    private EventTraceContext traceContext;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private EntityManager entityManager;

    private final MentorIngress mentor = mock(MentorIngress.class);
    /** What the mentor answers to the question of an event id; the default answer refuses it. */
    private final Map<String, Admission> answers = new ConcurrentHashMap<>();
    /** The payload that the question's receipt held when the mentor decided on it, by event id. */
    private final Map<String, String> heldWhenAdmitted = new ConcurrentHashMap<>();
    /** Event ids whose first admission meets a busy authority guard, as the mentor raises it. */
    private final Set<String> busyOnce = ConcurrentHashMap.newKeySet();

    private ProviderEventReceiver receiver;
    private long workspaceId;
    private long connectionId;
    private long accountId;

    @BeforeEach
    void install() {
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("signed-mentor-ingress"));
        workspaceId = Objects.requireNonNull(workspace.getId());
        var connection = new Connection(
                workspace,
                IntegrationKind.SLACK,
                TEAM,
                new ConnectionConfig.SlackConfig(TEAM, "UHEPHAESTUS", null, "Slack", null, Set.of()));
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        connectionId =
                Objects.requireNonNull(connections.saveAndFlush(connection).getId());

        var account = accounts.saveAndFlush(new Account("mentor-ingress-asker"));
        accountId = Objects.requireNonNull(account.getId());
        link(ACTOR, accountId);

        when(mentor.route(any(), any())).thenReturn(Producer.MENTOR);
        when(mentor.admit(any())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isTrue();
            IngressEnvelope envelope = call.getArgument(0);
            String eventId = envelope.eventKey().nativeEventId();
            if (busyOnce.remove(eventId)) throw new CannotAcquireLockException("An authority guard is busy");
            heldWhenAdmitted.put(eventId, String.valueOf(payload(eventId)));
            return answers.getOrDefault(eventId, new Admission.Admitted(UUID.randomUUID(), null));
        });
        var handoff = new SlackMentorHandoff(store, intake, connectionMetadata, identityResolver, mentor, mapper);
        receiver = new ProviderEventReceiver(
                store, subscriptions, connections, meters, traceContext, transactions, List.of(handoff));
        ReflectionTestUtils.setField(receiver, "entityManager", entityManager);
    }

    @AfterEach
    void closeReceiver() {
        ReflectionTestUtils.invokeMethod(receiver, "close");
    }

    private void link(String slackUserId, long account) {
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseGet(() ->
                        providers.saveAndFlush(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com")));
        var identity = new Identity();
        identity.setAccount(accounts.findById(account).orElseThrow());
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setTeamKey(TEAM);
        identity.setProviderUserKey(slackUserId);
        identities.saveAndFlush(identity);
    }

    @Test
    void shouldAdmitASignedDmOnceAndHandItsChangesToBothAcrossARouteChange() throws Exception {
        String root = SlackTs.ofInstant(Instant.now());
        var question = delivery("EvQuestion", message(root));

        // The first receipt is lost, and Slack sends the same delivery again.
        accept(question);
        accept(question);
        assertThat(deliveries("EvQuestion")).isOne();

        String source = SlackTs.ofInstant(Instant.now());
        accept(delivery("EvReply", message(source).put("thread_ts", root)));
        when(mentor.route(any(), any())).thenReturn(Producer.LEGACY);

        var edit = mapper.createObjectNode().put("subtype", "message_changed");
        var edited = message(source).put("thread_ts", root);
        String editRevision = SlackTs.ofInstant(Instant.now());
        edited.putObject("edited").put("ts", editRevision).put("user", "UOTHEREDITOR");
        edit.set("message", edited);
        accept(delivery("EvEdited", edit));
        accept(delivery("EvEdited", edit));
        var deletion = delivery("EvDelete", deletion(root));
        accept(deletion);

        var admitted = ArgumentCaptor.forClass(IngressEnvelope.class);
        verify(mentor, times(4)).admit(admitted.capture());
        var events = admitted.getAllValues();
        assertThat(events)
                .extracting(IngressEnvelope::kind)
                .containsExactly(
                        IngressKind.MESSAGE,
                        IngressKind.MESSAGE,
                        IngressKind.MESSAGE_EDITED,
                        IngressKind.MESSAGE_DELETED);
        assertThat(events.get(0).audience().threadRoot()).isNull();
        assertThat(events.get(1).audience().threadRoot()).isEqualTo(root);
        assertThat(events.get(2).audience()).isEqualTo(events.get(1).audience());
        assertThat(events.get(2).message()).isEqualTo(new MessageRef(source, editRevision));
        assertThat(events.get(2).actor()).isEqualTo(new VerifiedActor(ACTOR, accountId));
        assertThat(events.get(3).audience()).isEqualTo(events.get(0).audience());
        assertThat(events.get(3).message().nativeMessageId()).isEqualTo(root);
        assertThat(events.get(3).actor()).isEqualTo(new VerifiedActor(ACTOR, accountId));
        assertThat(events.get(0).eventKey()).isEqualTo(new ProviderEventKey(connectionId, "EvQuestion"));
        assertThat(events.get(0).binding()).isEqualTo(new Binding(workspaceId, connectionId, TEAM));
        assertThat(events.get(0).sourceRef()).isEqualTo("provider-event:" + rowId("EvQuestion"));
        assertThat(events.get(3).sourceRef()).isEqualTo("provider-event:" + rowId("EvDelete"));
        // The mentor's questions never reach the queue. Each change does, so the stored conversation is erased too.
        assertThat(state("EvQuestion")).isEqualTo("DONE");
        assertThat(state("EvReply")).isEqualTo("DONE");
        assertThat(state("EvEdited")).isEqualTo("QUEUED");
        assertThat(state("EvDelete")).isEqualTo("QUEUED");
    }

    @Test
    void shouldQueueASignedDmAndItsDeletionWhenTheApplicationsOwnIntakeProducesNoRoute() throws Exception {
        String source = SlackTs.ofInstant(Instant.now());
        var question = delivery("EvOwnQuestion", message(source));

        send(question, "wrong-secret").expectStatus().isUnauthorized().expectBody(Void.class);
        assertThat(deliveries("EvOwnQuestion")).isZero();
        send(question, SECRET).expectStatus().isAccepted().expectBody(Void.class);
        send(delivery("EvOwnDelete", deletion(source)), SECRET)
                .expectStatus()
                .isAccepted()
                .expectBody(Void.class);

        assertThat(state("EvOwnQuestion")).isEqualTo("QUEUED");
        assertThat(producer("EvOwnQuestion")).isNull();
        assertThat(state("EvOwnDelete")).isEqualTo("QUEUED");
    }

    @Test
    void shouldQueueAQuestionUnchangedAndStillTellTheMentorOfItsDeletionOnALegacyRoute() throws Exception {
        when(mentor.route(any(), any())).thenReturn(Producer.LEGACY);
        String source = SlackTs.ofInstant(Instant.now());
        byte[] question = delivery("EvLegacy", message(source));
        accept(question);
        verify(mentor, never()).admit(any());
        assertThat(state("EvLegacy")).isEqualTo("QUEUED");
        assertThat(payload("EvLegacy")).isEqualTo(new String(question, StandardCharsets.UTF_8));
        assertThat(producer("EvLegacy")).isNull();

        accept(delivery("EvLegacyDelete", deletion(source)));
        assertThat(state("EvLegacyDelete")).isEqualTo("QUEUED");
        verify(mentor).admit(any());
    }

    @Test
    void shouldKeepTheFirstStorageWhenSlackRedeliversAQuestionAfterTheRouteChanged() throws Exception {
        when(mentor.route(any(), any())).thenReturn(Producer.LEGACY);
        var queued = delivery("EvQueuedFirst", message(SlackTs.ofInstant(Instant.now())));
        accept(queued);
        when(mentor.route(any(), any())).thenReturn(Producer.MENTOR);
        accept(queued);
        assertThat(deliveries("EvQueuedFirst")).isOne();
        assertThat(state("EvQueuedFirst")).isEqualTo("QUEUED");
        verify(mentor, never()).admit(any());

        var handled = delivery("EvHandledFirst", message(SlackTs.ofInstant(Instant.now())));
        accept(handled);
        when(mentor.route(any(), any())).thenReturn(Producer.LEGACY);
        accept(handled);
        assertThat(deliveries("EvHandledFirst")).isOne();
        assertThat(state("EvHandledFirst")).isEqualTo("DONE");
        verify(mentor).admit(any());
    }

    @Test
    void shouldRetainNoContentAndAdmitNothingWhenTheAskerIsUnlinked() throws Exception {
        var event =
                delivery("EvUnlinked", message(SlackTs.ofInstant(Instant.now())).put("user", "UUNLINKED"));
        accept(event);
        var later = accounts.saveAndFlush(new Account("mentor-ingress-later"));
        link("UUNLINKED", Objects.requireNonNull(later.getId()));
        accept(event);

        assertThat(deliveries("EvUnlinked")).isOne();
        assertThat(state("EvUnlinked")).isEqualTo("DONE");
        assertThat(payload("EvUnlinked")).isEqualTo("{}");
        verify(mentor, never()).admit(any());
    }

    @Test
    void shouldAdmitNothingWhenTheQuestionIsOlderThanTheLatestActivation() throws Exception {
        String beforeReconnect = SlackTs.ofInstant(Instant.now().minusSeconds(60));
        audit.saveAndFlush(new ConnectionAudit(
                connections.findById(connectionId).orElseThrow(),
                "connection.state",
                IntegrationState.UNINSTALLED,
                IntegrationState.ACTIVE,
                "SYSTEM",
                null,
                null,
                null));

        accept(delivery("EvOld", message(beforeReconnect)));
        accept(delivery("EvNew", message(SlackTs.ofInstant(Instant.now()))));

        assertThat(payload("EvOld")).isEqualTo("{}");
        var admitted = ArgumentCaptor.forClass(IngressEnvelope.class);
        verify(mentor).admit(admitted.capture());
        assertThat(admitted.getValue().eventKey().nativeEventId()).isEqualTo("EvNew");
    }

    @Test
    void shouldAdmitAQuestionWhenTheConnectionOnlyStayedActive() throws Exception {
        String beforeTheChange = SlackTs.ofInstant(Instant.now().minusSeconds(60));
        audit.saveAndFlush(new ConnectionAudit(
                connections.findById(connectionId).orElseThrow(),
                "connection.state",
                IntegrationState.ACTIVE,
                IntegrationState.ACTIVE,
                "SYSTEM",
                null,
                null,
                null));

        accept(delivery("EvKept", message(beforeTheChange)));

        var admitted = ArgumentCaptor.forClass(IngressEnvelope.class);
        verify(mentor).admit(admitted.capture());
        assertThat(admitted.getValue().eventKey().nativeEventId()).isEqualTo("EvKept");
    }

    @Test
    void shouldRollBackWhenAWorkspacePurgeHoldsTheWorkspaceAndAdmitOnceOnTheRetry() throws Exception {
        String source = SlackTs.ofInstant(Instant.now());
        var question = delivery("EvPurgeRace", message(source));
        contendWithWorkspacePurge(question, "EvPurgeRace");
        accept(question);
        accept(question);
        assertThat(deliveries("EvPurgeRace")).isOne();

        var change = delivery("EvDeleteRace", deletion(source));
        contendWithWorkspacePurge(change, "EvDeleteRace");
        accept(change);
        accept(change);
        assertThat(deliveries("EvDeleteRace")).isOne();
        verify(mentor, times(2)).admit(any());
    }

    private void contendWithWorkspacePurge(byte[] event, String eventId) throws Exception {
        try (var replica = dataSource.getConnection();
                var lock = replica.prepareStatement("SELECT id FROM workspace WHERE id = ? FOR UPDATE")) {
            replica.setAutoCommit(false);
            lock.setLong(1, workspaceId);
            lock.executeQuery();
            // The webhook answers 503 for a database failure, and Slack sends the delivery again.
            assertThatThrownBy(() -> accept(event)).isInstanceOf(DataAccessException.class);
            assertThat(deliveries(eventId)).isZero();
            // The purge takes the connection next, so the failed receive must have released it.
            try (var connection =
                    replica.prepareStatement("SELECT id FROM connection WHERE id = ? FOR UPDATE NOWAIT")) {
                connection.setLong(1, connectionId);
                connection.executeQuery();
            }
            replica.rollback();
        }
    }

    @Test
    void shouldStoreNothingWhenHephaestusOrAnotherAppPostsOnAMentorRoute() throws Exception {
        String ts = SlackTs.ofInstant(Instant.now());
        accept(delivery("EvBotUser", message(ts).put("user", "UHEPHAESTUS")));
        accept(delivery("EvBotId", message(ts).put("bot_id", "BOTHER")));
        accept(delivery("EvAppId", message(ts).put("app_id", "AOTHER")));

        var edit = mapper.createObjectNode().put("subtype", "message_changed");
        var edited = message(ts).put("app_id", "AHEPHAESTUS");
        edited.putObject("edited").put("ts", SlackTs.ofInstant(Instant.now()));
        edit.set("message", edited);
        accept(delivery("EvBotEdit", edit));

        assertThat(deliveries("EvBotUser")).isZero();
        assertThat(deliveries("EvBotId")).isZero();
        assertThat(deliveries("EvAppId")).isZero();
        assertThat(state("EvBotEdit")).isEqualTo("QUEUED");
        verify(mentor, never()).admit(any());
    }

    @Test
    void shouldAdmitNothingWhenAnEditContradictsItsOwnRoute() throws Exception {
        String source = SlackTs.ofInstant(Instant.now());
        var changed = mapper.createObjectNode().put("subtype", "message_changed");
        var edited = message(source).put("channel", "DOTHER");
        edited.putObject("edited").put("ts", SlackTs.ofInstant(Instant.now()));
        changed.set("message", edited);

        accept(delivery("EvContradictoryEdit", changed));

        assertThat(state("EvContradictoryEdit")).isEqualTo("QUEUED");
        verify(mentor, never()).admit(any());
    }

    @Test
    void shouldKeepTheMessageOnlyWhenTheAdmissionOpenedItsRequest() throws Exception {
        var opened = delivery("EvOpened", message(SlackTs.ofInstant(Instant.now())));
        var refused = delivery("EvRefused", message(SlackTs.ofInstant(Instant.now())));
        var duplicate = delivery("EvDuplicate", message(SlackTs.ofInstant(Instant.now())));
        answers.put("EvOpened", new Admission.Admitted(UUID.randomUUID(), new RequestRef(UUID.randomUUID(), 1)));
        answers.put("EvDuplicate", new Admission.Duplicate(UUID.randomUUID()));

        accept(opened);
        accept(refused);
        accept(duplicate);

        // The mentor captures the author's authority while the receipt holds no text.
        assertThat(heldWhenAdmitted).containsEntry("EvOpened", "{}");
        assertThat(heldWhenAdmitted).containsEntry("EvRefused", "{}");
        assertThat(heldWhenAdmitted).containsEntry("EvDuplicate", "{}");
        assertThat(payload("EvOpened")).isEqualTo(new String(opened, StandardCharsets.UTF_8));
        assertThat(payload("EvRefused")).isEqualTo("{}");
        assertThat(payload("EvDuplicate")).isEqualTo("{}");
        assertThat(producer("EvRefused")).isEqualTo(Producer.MENTOR.name());
    }

    @Test
    void shouldAdmitADeletionThatNamesNoAuthorForTheAuthorOfItsStoredMessage() throws Exception {
        String source = SlackTs.ofInstant(Instant.now());
        accept(delivery("EvAuthored", message(source)));
        accept(withoutAuthor(delivery("EvAuthorless", deletion(source))));

        var admitted = ArgumentCaptor.forClass(IngressEnvelope.class);
        verify(mentor, times(2)).admit(admitted.capture());
        var envelope = admitted.getAllValues().get(1);
        assertThat(envelope.kind()).isEqualTo(IngressKind.MESSAGE_DELETED);
        assertThat(envelope.actor()).isEqualTo(new VerifiedActor(ACTOR, accountId));
        assertThat(envelope.message().nativeMessageId()).isEqualTo(source);
        assertThat(state("EvAuthorless")).isEqualTo("QUEUED");
    }

    @Test
    void shouldAdmitNothingWhenADeletionNamesNoAuthorAndNoStoredMessageHoldsOne() throws Exception {
        // A message of another channel and of an asker that no account links name the same timestamp.
        String source = SlackTs.ofInstant(Instant.now());
        accept(delivery("EvUnlinkedOriginal", message(source).put("user", "UUNLINKED")));
        var other = delivery("EvOtherChannel", message(source));
        accept(withChannel(other, "DOTHERCHANNEL"));
        accept(withoutAuthor(delivery("EvNoReceipt", deletion(source))));
        accept(withoutAuthor(delivery("EvNoMessage", deletion(SlackTs.ofInstant(Instant.now())))));

        verify(mentor, times(1)).admit(any());
        assertThat(state("EvNoReceipt")).isEqualTo("QUEUED");
        assertThat(state("EvNoMessage")).isEqualTo("QUEUED");
    }

    @Test
    void shouldNotTakeTheAuthorOfAnotherWorkspacesMessageForADeletionThatNamesNone() throws Exception {
        var other = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("other-mentor-ingress"));
        String source = SlackTs.ofInstant(Instant.now());
        insertReceipt(Objects.requireNonNull(other.getId()), "EvElsewhere", "DONE", receiptHeaders(source, true));

        accept(withoutAuthor(delivery("EvForeignOrigin", deletion(source))));

        verify(mentor, never()).admit(any());
        assertThat(state("EvForeignOrigin")).isEqualTo("QUEUED");
    }

    @Test
    void shouldFailTheReceiveAndStoreNothingWhileTheCaptureIsBusyAndAdmitOnceOnTheRetry() throws Exception {
        String source = SlackTs.ofInstant(Instant.now());
        var question = delivery("EvBusyQuestion", message(source));
        answers.put("EvBusyQuestion", new Admission.Admitted(UUID.randomUUID(), new RequestRef(UUID.randomUUID(), 1)));
        busyOnce.add("EvBusyQuestion");

        // Slack gets a 503 and sends the delivery again: the busy capture is no refusal, so nothing records one.
        assertThatThrownBy(() -> accept(question)).isInstanceOf(DataAccessException.class);
        assertThat(deliveries("EvBusyQuestion")).isZero();
        accept(question);
        accept(question);

        assertThat(deliveries("EvBusyQuestion")).isOne();
        assertThat(payload("EvBusyQuestion")).isEqualTo(new String(question, StandardCharsets.UTF_8));
        var change = delivery("EvBusyDelete", deletion(source));
        busyOnce.add("EvBusyDelete");
        assertThatThrownBy(() -> accept(change)).isInstanceOf(DataAccessException.class);
        assertThat(deliveries("EvBusyDelete")).isZero();
        accept(change);
        accept(change);

        assertThat(state("EvBusyDelete")).isEqualTo("QUEUED");
        var admitted = ArgumentCaptor.forClass(IngressEnvelope.class);
        // The busy attempt and its retry each reach the mentor; the redelivery after the commit never does.
        verify(mentor, times(4)).admit(admitted.capture());
        assertThat(admitted.getAllValues())
                .extracting(envelope -> envelope.eventKey().nativeEventId())
                .containsExactly("EvBusyQuestion", "EvBusyQuestion", "EvBusyDelete", "EvBusyDelete");
    }

    @Test
    void shouldNotTakeTheAuthorOfARowThatIsNotAHandledMentorReceipt() throws Exception {
        String source = SlackTs.ofInstant(Instant.now());
        // Neither a row of another producer nor one that the queue still holds is the mentor's receipt.
        insertReceipt(workspaceId, "EvOtherProducer", "DONE", receiptHeaders(source, false));
        insertReceipt(workspaceId, "EvStillQueued", "QUEUED", receiptHeaders(source, true));

        accept(withoutAuthor(delivery("EvNotAReceipt", deletion(source))));

        verify(mentor, never()).admit(any());
        assertThat(state("EvNotAReceipt")).isEqualTo("QUEUED");
    }

    @Test
    void shouldNameTheSourceAndAuthorOnlyOnTheReceiptOfALinkedAskersMessage() throws Exception {
        String linked = SlackTs.ofInstant(Instant.now());
        String unlinked = SlackTs.ofInstant(Instant.now());
        accept(delivery("EvHeaderLinked", message(linked)));
        accept(delivery("EvHeaderUnlinked", message(unlinked).put("user", "UUNLINKED")));

        assertThat(header("EvHeaderLinked", ProviderEvent.SLACK_SOURCE)).isEqualTo(CHANNEL + "/" + linked);
        assertThat(header("EvHeaderLinked", ProviderEvent.SLACK_SOURCE_AUTHOR)).isEqualTo(ACTOR);
        assertThat(header("EvHeaderUnlinked", ProviderEvent.SLACK_SOURCE)).isNull();
        assertThat(header("EvHeaderUnlinked", ProviderEvent.SLACK_SOURCE_AUTHOR))
                .isNull();
    }

    private ObjectNode message(String ts) {
        return mapper.createObjectNode()
                .put("user", ACTOR)
                .put("ts", ts)
                .put("text", "Please help with <https://example.test/archives/DOTHER/p123|a different thread>");
    }

    private ObjectNode deletion(String deletedTs) {
        var deletion = mapper.createObjectNode()
                .put("subtype", "message_deleted")
                .put("deleted_ts", deletedTs)
                .put("event_ts", SlackTs.ofInstant(Instant.now()));
        deletion.set("previous_message", message(deletedTs));
        return deletion;
    }

    private byte[] delivery(String eventId, ObjectNode event) {
        event.put("type", "message").put("channel", CHANNEL).put("channel_type", "im");
        var envelope = mapper.createObjectNode()
                .put("type", "event_callback")
                .put("team_id", TEAM)
                .put("event_id", eventId);
        envelope.set("event", event);
        return mapper.writeValueAsBytes(envelope);
    }

    private WebTestClient.ResponseSpec send(byte[] body, String secret) throws GeneralSecurityException {
        String ts = Long.toString(Instant.now().getEpochSecond());
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        mac.update(("v0:" + ts + ":").getBytes(StandardCharsets.UTF_8));
        return http.post()
                .uri(ApiWebTestClient.root(context, "/webhooks/slack"))
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-Slack-Request-Timestamp", ts)
                .header("X-Slack-Signature", "v0=" + HexFormat.of().formatHex(mac.doFinal(body)))
                .bodyValue(body)
                .exchange();
    }

    /** The receiver as the webhook pipeline calls it after it verified the signature. */
    private void accept(byte[] body) {
        var subjects = new SlackSubjectKeyDeriver();
        var payload = mapper.readTree(body);
        receiver.receive(
                IntegrationKind.SLACK,
                subjects.deriveSubject(payload, Map.of()),
                subjects.deriveDedupKey(body, Map.of()),
                Map.of(),
                body);
    }

    private long deliveries(String eventId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM provider_event WHERE workspace_id = ? AND delivery_key = ?",
                Long.class,
                workspaceId,
                "slack-" + eventId));
    }

    private long rowId(String eventId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM provider_event WHERE workspace_id = ? AND delivery_key = ?",
                Long.class,
                workspaceId,
                "slack-" + eventId));
    }

    private @Nullable String state(String eventId) {
        return jdbc.queryForObject(
                "SELECT state FROM provider_event WHERE workspace_id = ? AND delivery_key = ?",
                String.class,
                workspaceId,
                "slack-" + eventId);
    }

    private @Nullable String payload(String eventId) {
        return jdbc.queryForObject(
                "SELECT convert_from(payload, 'UTF8') FROM provider_event WHERE workspace_id = ? AND delivery_key = ?",
                String.class,
                workspaceId,
                "slack-" + eventId);
    }

    private Map<String, String> receiptHeaders(String source, boolean producer) {
        var headers = new LinkedHashMap<String, String>();
        if (producer) headers.put(ProviderEvent.PRODUCER, Producer.MENTOR.name());
        headers.put(ProviderEvent.SLACK_SOURCE, CHANNEL + "/" + source);
        headers.put(ProviderEvent.SLACK_SOURCE_AUTHOR, ACTOR);
        return headers;
    }

    private void insertReceipt(long workspace, String eventId, String state, Map<String, String> headers) {
        jdbc.update(
                """
                INSERT INTO provider_event
                  (workspace_id, provider, subject, scope_key, delivery_key, headers, payload, state, attempt, failures,
                   lease_epoch, ended_at)
                VALUES (?, 'slack', 'slack.TMENTOR.UASKER.message_im', ?, ?, CAST(? AS jsonb), '{}', ?, 0, 0, 0,
                        CASE WHEN ? = 'QUEUED' THEN NULL ELSE now() END)
                """,
                workspace,
                workspace + ":slack.TMENTOR.UASKER",
                "slack-" + eventId,
                mapper.writeValueAsString(headers),
                state,
                state);
    }

    /** A delivery whose message names no author, as Slack sends some deletions. */
    private byte[] withoutAuthor(byte[] delivery) {
        var envelope = (ObjectNode) mapper.readTree(delivery);
        ((ObjectNode) envelope.path("event").path("previous_message")).remove("user");
        return mapper.writeValueAsBytes(envelope);
    }

    private byte[] withChannel(byte[] delivery, String channel) {
        var envelope = (ObjectNode) mapper.readTree(delivery);
        ((ObjectNode) envelope.path("event")).put("channel", channel);
        return mapper.writeValueAsBytes(envelope);
    }

    private @Nullable String header(String eventId, String name) {
        return jdbc.queryForObject(
                "SELECT headers->>? FROM provider_event WHERE workspace_id = ? AND delivery_key = ?",
                String.class,
                name,
                workspaceId,
                "slack-" + eventId);
    }

    private @Nullable String producer(String eventId) {
        return jdbc.queryForObject(
                "SELECT headers->>? FROM provider_event WHERE workspace_id = ? AND delivery_key = ?",
                String.class,
                ProviderEvent.PRODUCER,
                workspaceId,
                "slack-" + eventId);
    }
}
