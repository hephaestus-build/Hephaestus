package de.tum.cit.aet.hephaestus.mentor.slack.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLookup;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTraceContext;
import de.tum.cit.aet.hephaestus.connections.inbox.InboxArrivals;
import de.tum.cit.aet.hephaestus.connections.inbox.InboxArrivals.Arrival;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventDispatch;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandlerResolver;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver.Reception;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver.Reception.Stored;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEventHandling;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackEventResources;
import de.tum.cit.aet.hephaestus.connections.provider.slack.webhook.SlackSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRequest;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreScope;
import de.tum.cit.aet.hephaestus.delivery.action.SlackAnswerDeletions;
import de.tum.cit.aet.hephaestus.mentor.slack.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.mentor.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackChannelConsentGate;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackChannelErasure;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackParticipantConsentService;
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
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Signed DMs through the real inbox. The HTTP cases run the application's own intake, whose route is the queue's. The
 * other cases run the real receiver and handoff with the mentor's port stubbed: what it is told, and what the inbox
 * keeps.
 */
class SlackMentorIngressIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String TEAM = "TMENTOR";
    private static final String ACTOR = "UASKER";
    private static final String CHANNEL = "DMENTOR";

    @Value("${hephaestus.integration.slack.signing-secret}")
    private String signingSecret;

    @Autowired
    private ProviderEventHandlerResolver resolver;

    @Autowired
    private AgentActions actions;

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
    private InboxArrivals inboxArrivals;

    @Autowired
    private ProviderEventDispatch dispatch;

    @Autowired
    private ConnectionProblemRecorder problems;

    @Autowired
    private ConnectionLookup lookup;

    @Autowired
    private MessageTeams slack;

    @Autowired
    private SlackMonitoredChannelRepository channels;

    @Autowired
    private SlackChannelConsentGate consent;

    @Autowired
    private SlackParticipantConsentGate participants;

    @Autowired
    private SlackParticipantConsentRepository decisions;

    @Autowired
    private SlackParticipantConsentService participantConsent;

    @Autowired
    private SlackChannelErasure channelErasure;

    @Autowired
    private EventTraceContext traceContext;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private MeterRegistry meters;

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
                workspace.getId(), IntegrationKind.SLACK, new SlackConfig(TEAM, "UHEPHAESTUS", null, "Slack", null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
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
        receiver = receiver(true);
    }

    private ProviderEventReceiver receiver(boolean conversationIngestEnabled) {
        return new ProviderEventReceiver(
                store,
                inboxArrivals,
                resolver,
                lookup,
                meters,
                traceContext,
                transactions,
                List.of(handoff(conversationIngestEnabled)));
    }

    private SlackMentorHandoff handoff(boolean conversationIngestEnabled) {
        return new SlackMentorHandoff(
                mapper,
                context.getBean(SlackAnswerDeletions.class),
                slack,
                identityResolver,
                mentor,
                channels,
                consent,
                participants,
                conversationIngestEnabled);
    }

    private UUID answer(String channel, String key, boolean written) {
        String lane = "slack_reply:" + UUID.randomUUID();
        var body = mapper.createObjectNode().put("turnId", UUID.randomUUID().toString());
        body.putObject("reply").put("team", TEAM).put("channel", channel).put("kind", "ANSWER");
        UUID id = actions.enqueue(new ActionRequest(
                ActionKind.SLACK_POST,
                workspaceId,
                lane,
                lane,
                key,
                body,
                null,
                5,
                null,
                null,
                new RestoreScope.SourceTime(Instant.now())));
        var first = ActionTestSupport.claimLane(jdbc, mapper, lane, context).orElseThrow();
        if (written) assertThat(first.fence().beginWrite()).isTrue();
        return id;
    }

    private String answerKey(String source) {
        return DeliveryKeys.key(DeliveryKeys.Kind.SLACK, workspaceId, TEAM, CHANNEL, source);
    }

    private String answerState(UUID id) {
        return Objects.requireNonNull(jdbc.queryForObject("""
                SELECT wanted || '/' || state || '/' || coalesce(slack_retry_block, '-') FROM agent_action WHERE id = ?
                """, String.class, id));
    }

    @Test
    void shouldRestrictTheDeletionToTheBotsAnswerOrToStartedAnswersInItsDmWithoutMetadata() {
        String key = answerKey("question");
        UUID first = answer(CHANNEL, key, true);
        UUID second = answer(CHANNEL, answerKey("second"), true);
        UUID third = answer(CHANNEL, answerKey("third"), true);
        UUID newAnswer = answer(CHANNEL, answerKey("new"), false);
        UUID other = answer("DOTHER", answerKey("elsewhere"), true);
        String ts = SlackTs.ofInstant(Instant.now().minusSeconds(10));
        var deletion = deletion(ts);
        var previous = message(ts).put("user", "UOTHER");
        deletion.set("previous_message", previous);
        accept(delivery("EvOtherAuthor", deletion));
        assertThat(answerState(first)).isEqualTo("PRESENT/EXECUTING/-");

        previous.put("user", "UHEPHAESTUS");
        previous.putObject("metadata")
                .put("event_type", DeliveryKeys.SLACK_EVENT_TYPE)
                .putObject("event_payload")
                .put("v", 1)
                .put("kind", "answer")
                .put("key", key);
        accept(delivery("EvKeyed", deletion));
        assertThat(answerState(first)).isEqualTo("PRESENT/EXECUTING/REMOVED");
        assertThat(answerState(second)).isEqualTo("PRESENT/EXECUTING/-");

        previous.remove("metadata");
        accept(delivery("EvWithoutMetadata", deletion));
        assertThat(answerState(second)).isEqualTo("PRESENT/EXECUTING/REMOVED");
        assertThat(answerState(third)).isEqualTo("PRESENT/EXECUTING/REMOVED");
        assertThat(answerState(newAnswer)).isEqualTo("PRESENT/EXECUTING/-");
        assertThat(answerState(other)).isEqualTo("PRESENT/EXECUTING/-");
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
        identity.setProviderTeamId(TEAM);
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
        var receivedAt = jdbc.queryForObject(
                "SELECT received_at FROM provider_event WHERE workspace_id = ? AND id = ?",
                (row, index) -> row.getTimestamp(1).toInstant(),
                workspaceId,
                rowId("EvQuestion"));
        assertThat(events.get(0).receivedAt()).isEqualTo(receivedAt);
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
        send(question, signingSecret).expectStatus().isAccepted().expectBody(Void.class);
        send(delivery("EvOwnDelete", deletion(source)), signingSecret)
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
        byte[] question = ("\uFEFF  "
                        + new String(
                                delivery("EvLegacy", message(source).put("text", "Grüße 👋")), StandardCharsets.UTF_8)
                        + "\n")
                .getBytes(StandardCharsets.UTF_8);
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
    void shouldRollBackTheReceiptWhenTheMessageCannotBeRead() {
        var signed = delivery("EvMalformed", message(SlackTs.ofInstant(Instant.now())));
        var event = new SlackSubjectKeyDeriver().read(mapper.readTree(signed));
        byte[] malformed = "{".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> receiver.receive(IntegrationKind.SLACK, event, "slack-EvMalformed", malformed))
                .isInstanceOf(JacksonException.class);
        assertThat(deliveries("EvMalformed")).isZero();
        verify(mentor, never()).admit(any());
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
    void shouldAdmitOnlyAQuestionFromAfterTheLatestActivation() throws Exception {
        Instant activation = Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.MICROS);
        jdbc.update("UPDATE connection SET activated_at = ? WHERE id = ?", Timestamp.from(activation), connectionId);

        accept(delivery("EvBefore", message(SlackTs.ofInstant(activation.minusSeconds(60)))));
        accept(delivery("EvAfter", message(SlackTs.ofInstant(activation.plusSeconds(1)))));

        assertThat(payload("EvBefore")).isEqualTo("{}");
        var admitted = ArgumentCaptor.forClass(IngressEnvelope.class);
        verify(mentor).admit(admitted.capture());
        assertThat(admitted.getValue().eventKey().nativeEventId()).isEqualTo("EvAfter");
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
    void shouldStoreAChannelMessageOnlyWhileItsChannelHasConsent() throws Exception {
        for (var state : ConsentState.values()) {
            seedChannel("C" + state, state);
            String eventId = "EvChannel" + state;
            send(channelDelivery(eventId, "C" + state, message(SlackTs.ofInstant(Instant.now()))), signingSecret)
                    .expectStatus()
                    .isAccepted()
                    .expectBody(Void.class);
            assertThat(deliveries(eventId)).as("%s", state).isEqualTo(state == ConsentState.ACTIVE ? 1 : 0);
        }

        accept(channelDelivery("EvUnlisted", "CUNLISTED", message(SlackTs.ofInstant(Instant.now()))));
        assertThat(deliveries("EvUnlisted")).isZero();
        // The channel can have consent in another Slack team only.
        jdbc.update("UPDATE slack_monitored_channel SET slack_team_id = 'TOTHER' WHERE slack_channel_id = 'CACTIVE'");
        accept(channelDelivery("EvOtherTeam", "CACTIVE", message(SlackTs.ofInstant(Instant.now()))));
        assertThat(deliveries("EvOtherTeam")).isZero();
    }

    @Test
    void shouldStoreNoChannelMessageAndNoEditWhenItsAuthorOptedOut() throws Exception {
        seedChannel("CSHARED", ConsentState.ACTIVE);
        jdbc.update(
                "UPDATE slack_monitored_channel SET consent_announced_at = now() WHERE slack_channel_id = 'CSHARED'");
        String before = SlackTs.ofInstant(Instant.now().minusSeconds(60));
        decisions.decide(workspaceId, ACTOR, true, Instant.now().minusSeconds(30));
        String after = SlackTs.ofInstant(Instant.now());

        accept(channelDelivery("EvRefused", "CSHARED", message(after)));
        accept(groupDelivery("EvRefusedInGroup", "CSHARED", message(after)));
        accept(channelDelivery("EvRefusedEdit", "CSHARED", edit(before, ACTOR)));
        // Another app can post in the name of the person.
        accept(channelDelivery("EvRefusedThroughApp", "CSHARED", message(after).put("bot_id", "BOTHER")));
        accept(channelDelivery("EvOther", "CSHARED", message(after).put("user", "UOTHER")));
        accept(channelDelivery("EvOtherEdit", "CSHARED", edit(before, "UOTHER")));
        accept(channelDelivery("EvDeleted", "CSHARED", deletion(before)));
        accept(delivery("EvOwnDm", message(after)));

        for (String refused : List.of("EvRefused", "EvRefusedInGroup", "EvRefusedEdit", "EvRefusedThroughApp"))
            assertThat(deliveries(refused)).as(refused).isZero();
        for (String kept : List.of("EvOther", "EvOtherEdit", "EvDeleted", "EvOwnDm"))
            assertThat(deliveries(kept)).as(kept).isOne();
    }

    @Test
    void shouldStoreAnEditOfAnEarlierMessageWhenItsAuthorAllowsTheirMessagesAgain() throws Exception {
        seedChannel("CAGAIN", ConsentState.ACTIVE);
        String before = SlackTs.ofInstant(Instant.now().minusSeconds(60));
        decisions.decide(workspaceId, ACTOR, false, Instant.now().minusSeconds(30));

        accept(channelDelivery("EvBeforeTheChoice", "CAGAIN", message(before)));
        accept(channelDelivery("EvEditAfterTheChoice", "CAGAIN", edit(before, ACTOR)));

        assertThat(deliveries("EvBeforeTheChoice")).isZero();
        assertThat(deliveries("EvEditAfterTheChoice")).isOne();
    }

    @Test
    void shouldStoreNoChannelMessageWhenItNamesNoAuthorAndNoApp() throws Exception {
        seedChannel("CNOBODY", ConsentState.ACTIVE);
        String ts = SlackTs.ofInstant(Instant.now());
        var unnamed = message(ts);
        unnamed.remove("user");
        var unnamedEdit = edit(ts, ACTOR);
        ((ObjectNode) unnamedEdit.path("message")).remove("user");
        var app = message(ts).put("bot_id", "BOTHER");
        app.remove("user");

        accept(channelDelivery("EvUnnamed", "CNOBODY", unnamed));
        accept(channelDelivery("EvUnnamedEdit", "CNOBODY", unnamedEdit));
        accept(channelDelivery("EvApp", "CNOBODY", app));

        assertThat(deliveries("EvUnnamed")).isZero();
        assertThat(deliveries("EvUnnamedEdit")).isZero();
        assertThat(mapper.readTree(Objects.requireNonNull(payload("EvApp"))))
                .isEqualTo(mapper.readTree("""
                {"team_id":"TMENTOR","event":{"type":"message","channel":"CNOBODY","channel_type":"channel",
                 "ts":"%s","bot_id":"BOTHER"}}
                """.formatted(ts)));
    }

    @Test
    void shouldKeepOnlyTheFieldsOfAChannelMessageThatItsHandlerReads() throws Exception {
        seedChannel("CFIELDS", ConsentState.ACTIVE);
        String root = SlackTs.ofInstant(Instant.now().minusSeconds(60));
        String ts = SlackTs.ofInstant(Instant.now());
        var reply = message(ts).put("subtype", "thread_broadcast").put("thread_ts", root);
        reply.set("root", message(root).put("user", "UOTHER"));
        reply.putArray("attachments").add(message(root).put("author_id", "UOTHER"));
        var edited = edit(ts, ACTOR);
        ((ObjectNode) edited.path("message")).put("text", "new words").set("root", message(root));
        edited.set("previous_message", message(ts));

        accept(channelDelivery("EvReply", "CFIELDS", reply));
        accept(channelDelivery("EvEdit", "CFIELDS", edited));

        assertThat(mapper.readTree(Objects.requireNonNull(payload("EvReply")))).isEqualTo(mapper.readTree("""
                {"team_id":"TMENTOR","event":{"type":"message","subtype":"thread_broadcast","channel":"CFIELDS",
                 "channel_type":"channel","ts":"%s","thread_ts":"%s","user":"UASKER","text":"%s"}}
                """.formatted(
                        ts, root, message(ts).path("text").asString())));
        String editedAt = edited.path("message").path("edited").path("ts").asString();
        assertThat(mapper.readTree(Objects.requireNonNull(payload("EvEdit"))))
                .isEqualTo(mapper.readTree("""
                {"team_id":"TMENTOR","event":{"type":"message","subtype":"message_changed","channel":"CFIELDS",
                 "channel_type":"channel","message":{"edited":{"ts":"%s"},"ts":"%s","user":"UASKER","text":"new words"}}}
                """.formatted(editedAt, ts)));
    }

    @Test
    void shouldStoreNoChannelMessageWhenTheChoiceOfItsAuthorCannotBeRead() throws Exception {
        seedChannel("CCHOOSING", ConsentState.ACTIVE);
        var event = channelDelivery("EvChoosing", "CCHOOSING", message(SlackTs.ofInstant(Instant.now())));
        var choosing = HeldTransaction.holdIn(
                transactions, jdbc, () -> optOut(ACTOR, Instant.now().minusSeconds(30)));

        // The webhook answers 503 for a database failure, and Slack sends the delivery again.
        var refused = CompletableFuture.runAsync(() -> accept(event));
        choosing.commitAfter(refused, () -> {
            assertThatThrownBy(refused::join).hasCauseInstanceOf(DataAccessException.class);
            assertThat(deliveries("EvChoosing")).isZero();
        });
        accept(event);

        assertThat(deliveries("EvChoosing")).isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepNoWordsWhenAnAuthorOptsOutWhileTheirMessageIsStored(boolean edited) throws Exception {
        seedChannel("CSTORING", ConsentState.ACTIVE);
        String ts = SlackTs.ofInstant(Instant.now());
        var event = channelDelivery("EvStoring", "CSTORING", edited ? edit(ts, ACTOR) : message(ts));
        var storing = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> assertThat(arrive("EvStoring", "CSTORING", event)).isTrue());

        var withdrawn = CompletableFuture.runAsync(
                () -> transactions.executeWithoutResult(status -> optOut(ACTOR, Instant.now())));
        storing.commitAfter(withdrawn, () -> assertThat(withdrawn).isNotDone());
        withdrawn.get(20, TimeUnit.SECONDS);

        assertThat(state("EvStoring")).isEqualTo("DONE");
        assertThat(payload("EvStoring")).isEmpty();
        // The row stays, so the delivery that Slack repeats adds none.
        accept(event);
        assertThat(payload("EvStoring")).isEmpty();
    }

    private void optOut(String slackUserId, Instant decidedAt) {
        participantConsent.requestChannelMessageOptOut(workspaceId, TEAM, slackUserId, null, decidedAt, fact -> {});
    }

    private boolean arrive(String eventId, String channelId, byte[] event) {
        return inboxArrivals.receive(
                connectionId,
                new Arrival(
                        workspaceId,
                        IntegrationKind.SLACK,
                        "slack." + TEAM + "." + channelId + ".message",
                        "slack-" + eventId,
                        false,
                        ProviderEvents.from("https://slack.com"),
                        event),
                handoff(true));
    }

    private ObjectNode edit(String ts, String author) {
        var edit = mapper.createObjectNode().put("subtype", "message_changed");
        var edited = message(ts).put("user", author);
        edited.putObject("edited").put("ts", SlackTs.ofInstant(Instant.now())).put("user", author);
        edit.set("message", edited);
        return edit;
    }

    private byte[] groupDelivery(String eventId, String channelId, ObjectNode event) {
        var envelope = (ObjectNode) mapper.readTree(channelDelivery(eventId, channelId, event));
        ((ObjectNode) envelope.path("event")).put("channel_type", "mpim");
        return mapper.writeValueAsBytes(envelope);
    }

    @Test
    void shouldStoreNoChannelMessageWhenTheInstanceReadsNoConversations() throws Exception {
        seedChannel("COFF", ConsentState.ACTIVE);
        var off = receiver(false);
        try {
            var event = channelDelivery("EvOff", "COFF", message(SlackTs.ofInstant(Instant.now())));
            var deleted = channelDelivery("EvOffDelete", "COFF", deletion(SlackTs.ofInstant(Instant.now())));
            assertThat(receive(off, event)).isEqualTo(new Stored(0));
            assertThat(receive(off, deleted)).isEqualTo(new Stored(0));
        } finally {
            ReflectionTestUtils.invokeMethod(off, "close");
        }
        assertThat(deliveries("EvOff")).isZero();
        assertThat(deliveries("EvOffDelete")).isZero();
    }

    @Test
    void shouldStoreNoChannelMessageWhenItsConsentEndsAtThatMoment() throws Exception {
        seedChannel("CPAUSING", ConsentState.ACTIVE);
        var event = channelDelivery("EvPausing", "CPAUSING", message(SlackTs.ofInstant(Instant.now())));
        var pausing = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.update("UPDATE slack_monitored_channel SET consent_state = 'PAUSED'"
                        + " WHERE slack_channel_id = 'CPAUSING'"));

        // The webhook answers 503 for a database failure, and Slack sends the delivery again.
        var refused = CompletableFuture.runAsync(() -> accept(event));
        pausing.commitAfter(
                refused, () -> assertThatThrownBy(refused::join).hasCauseInstanceOf(DataAccessException.class));
        accept(event);

        assertThat(deliveries("EvPausing")).isZero();
    }

    @Test
    void shouldEraseAChannelMessageThatIsStoredWhileItsConsentIsRevoked() throws Exception {
        seedChannel("CREVOKING", ConsentState.ACTIVE);
        var event = channelDelivery("EvRevoking", "CREVOKING", message(SlackTs.ofInstant(Instant.now())));
        var storing = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> assertThat(arrive("EvRevoking", "CREVOKING", event)).isTrue());

        var revoked = CompletableFuture.runAsync(() -> channelErasure.erase(workspaceId, "CREVOKING", Instant.now()));
        storing.commitAfter(revoked, () -> assertThat(revoked).isNotDone());
        revoked.get(20, TimeUnit.SECONDS);

        assertThat(deliveries("EvRevoking")).isZero();
    }

    @Test
    void shouldKeepOnlyWhichMessageWasDeletedInAChannelThatOnceHadConsent() throws Exception {
        String ts = SlackTs.ofInstant(Instant.now());
        seedChannel("CONCE", ConsentState.PAUSED);
        jdbc.update("UPDATE slack_monitored_channel SET consent_announced_at = now() WHERE slack_channel_id = 'CONCE'");
        seedChannel("CNEVER", ConsentState.PENDING);

        accept(channelDelivery("EvOnceDelete", "CONCE", deletion(ts)));
        accept(channelDelivery("EvNeverDelete", "CNEVER", deletion(ts)));

        var expected = mapper.readTree("""
                {"team_id":"TMENTOR","event":{"type":"message","subtype":"message_deleted",
                 "channel":"CONCE","deleted_ts":"%s"}}
                """.formatted(ts));
        assertThat(mapper.readTree(Objects.requireNonNull(payload("EvOnceDelete"))))
                .isEqualTo(expected);
        assertThat(jdbc.queryForObject(
                        "SELECT payload FROM provider_event WHERE workspace_id = ? AND id = ?",
                        byte[].class,
                        workspaceId,
                        rowId("EvOnceDelete")))
                .isEqualTo(mapper.writeValueAsBytes(expected));
        assertThat(deliveries("EvNeverDelete")).isZero();
    }

    /** The mentor hears of the deleted question too: its own copy holds the same words. */
    @Test
    void shouldTakeAndHandleOnlyTheDeletionsOfASuspendedWorkspaceWhoseTokenIsRefused() throws Exception {
        String ts = SlackTs.ofInstant(Instant.now());
        accept(delivery("EvAsked", message(ts)));
        for (String channelId : List.of("CKEPT", "CGONE")) {
            seedChannel(channelId, ConsentState.ACTIVE);
            new SlackThreadTestSupport(jdbc).seedMessage(workspaceId, TEAM, channelId, ts, null, "private words");
        }
        jdbc.update(
                "UPDATE slack_monitored_channel SET consent_announced_at = now() WHERE workspace_id = ?", workspaceId);
        accept(channelDelivery("EvWaitsForTheResume", "CGONE", message(SlackTs.ofInstant(Instant.now()))));
        assertThat(state("EvWaitsForTheResume")).isEqualTo("QUEUED");
        problems.report(connectionId, workspaceId, ConnectionProblemType.CREDENTIAL_REFUSED, false);
        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspaceId);
        String later = SlackTs.ofInstant(Instant.now());

        accept(delivery("EvNewWhileSuspended", message(later)));
        accept(channelDelivery("EvNewInChannel", "CKEPT", message(later)));
        accept(delivery("EvDmDeleted", deletion(ts)));
        accept(channelDelivery("EvMessageDeleted", "CKEPT", deletion(ts)));
        accept(channelEvent("EvChannelDeleted", "channel_deleted", "CGONE"));
        assertThat(deliveries("EvNewWhileSuspended")).isZero();
        assertThat(deliveries("EvNewInChannel")).isZero();
        handleQueued(3);

        var admitted = ArgumentCaptor.forClass(IngressEnvelope.class);
        verify(mentor, times(2)).admit(admitted.capture());
        assertThat(admitted.getAllValues())
                .extracting(IngressEnvelope::kind)
                .containsExactly(IngressKind.MESSAGE, IngressKind.MESSAGE_DELETED);
        assertThat(state("EvDmDeleted")).isEqualTo("DONE");
        assertThat(state("EvMessageDeleted")).isEqualTo("DONE");
        assertThat(deliveries("EvWaitsForTheResume")).isZero();
        assertThat(jdbc.queryForList(
                        "SELECT text FROM slack_message WHERE workspace_id = ? AND text IS NOT NULL",
                        String.class,
                        workspaceId))
                .isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT consent_state FROM slack_monitored_channel WHERE slack_channel_id = 'CGONE'",
                        String.class))
                .isEqualTo("REVOKED");
    }

    /** The app joined the channel before the suspension. Its join would list the channel that Slack deleted since. */
    @Test
    void shouldListNoDeletedChannelWhenTheJoinOfTheAppStillWaits() throws Exception {
        seedChannel("CREVOKED", ConsentState.REVOKED);
        for (String channelId : List.of("CNEVERLISTED", "CREVOKED"))
            accept(channelEvent("EvJoined" + channelId, "member_joined_channel", channelId));
        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspaceId);
        for (String channelId : List.of("CNEVERLISTED", "CREVOKED")) {
            assertThat(state("EvJoined" + channelId)).isEqualTo("QUEUED");
            accept(channelEvent("EvDeleted" + channelId, "channel_deleted", channelId));
        }

        handleQueued(2);
        jdbc.update("UPDATE workspace SET status = 'ACTIVE' WHERE id = ?", workspaceId);
        handleQueued(0);

        assertThat(deliveries("EvJoinedCNEVERLISTED")).isZero();
        assertThat(deliveries("EvJoinedCREVOKED")).isZero();
        assertThat(jdbc.queryForList(
                        "SELECT slack_channel_id || ' ' || consent_state FROM slack_monitored_channel"
                                + " WHERE workspace_id = ?",
                        String.class,
                        workspaceId))
                .containsExactly("CREVOKED REVOKED");
    }

    /** The deletion finds no channel, because the server that handles the join has not committed it yet. */
    @Test
    void shouldEraseAChannelThatIsListedWhileItsDeletionRuns() throws Exception {
        accept(channelEvent("EvJoined", "member_joined_channel", "CJOINING"));
        assertThat(StoredEventHandling.claim(store, resolver, Duration.ofMinutes(2)))
                .isPresent();
        accept(channelEvent("EvDeleted", "channel_deleted", "CJOINING"));
        var listing = HeldTransaction.holdIn(transactions, jdbc, () -> {
            jdbc.queryForList("SELECT id FROM connection WHERE id = ? FOR UPDATE", connectionId);
            jdbc.queryForList("SELECT id FROM provider_event WHERE id = ? FOR KEY SHARE", rowId("EvJoined"));
            seedChannel("CJOINING", ConsentState.PENDING);
        });

        var deleted = CompletableFuture.runAsync(() -> handleQueued(1));
        listing.commitAfter(deleted, () -> assertThat(deleted).isNotDone());
        deleted.get(20, TimeUnit.SECONDS);

        assertThat(deliveries("EvJoined")).isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT consent_state FROM slack_monitored_channel WHERE slack_channel_id = 'CJOINING'",
                        String.class))
                .isEqualTo("REVOKED");
    }

    /** Claims and handles exactly this many events with the handlers of the application. */
    private void handleQueued(int count) {
        for (int handled = 0; handled < count; handled++) {
            var claimed = StoredEventHandling.claim(store, resolver, Duration.ofMinutes(2))
                    .orElseThrow();
            boolean erased = StoredEventHandling.dispatch(
                    dispatch,
                    claimed,
                    resolver.dispatch(claimed.event().subject()).orElseThrow());
            if (!erased)
                assertThat(store.complete(claimed.id(), claimed.leaseEpoch())).isTrue();
        }
        assertThat(StoredEventHandling.claim(store, resolver, Duration.ofMinutes(2)))
                .isEmpty();
    }

    private void seedChannel(String channelId, ConsentState state) {
        new SlackThreadTestSupport(jdbc).seedChannel(workspaceId, TEAM, channelId, state.name());
    }

    private byte[] channelDelivery(String eventId, String channelId, ObjectNode event) {
        var envelope = (ObjectNode) mapper.readTree(delivery(eventId, event));
        ((ObjectNode) envelope.path("event")).put("channel", channelId).put("channel_type", "channel");
        return mapper.writeValueAsBytes(envelope);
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
        insertReceipt(Objects.requireNonNull(other.getId()), "EvElsewhere", "DONE", source, true);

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
        insertReceipt(workspaceId, "EvOtherProducer", "DONE", source, false);
        insertReceipt(workspaceId, "EvStillQueued", "QUEUED", source, true);
        insertReceipt(workspaceId, "EvOtherTool", "DONE", source, true);
        jdbc.update(
                "UPDATE provider_event SET provider = 'github' WHERE workspace_id = ? AND id = ?",
                workspaceId,
                rowId("EvOtherTool"));

        accept(withoutAuthor(delivery("EvNotAReceipt", deletion(source))));

        verify(mentor, never()).admit(any());
        assertThat(state("EvNotAReceipt")).isEqualTo("QUEUED");
    }

    @Test
    void shouldNameTheSourceOfEachMessageAndTheAuthorOnlyOnTheReceiptOfALinkedAsker() throws Exception {
        String linked = SlackTs.ofInstant(Instant.now());
        String unlinked = SlackTs.ofInstant(Instant.now());
        accept(delivery("EvHeaderLinked", message(linked)));
        accept(delivery("EvHeaderUnlinked", message(unlinked).put("user", "UUNLINKED")));

        assertThat(receipt("EvHeaderLinked"))
                .containsEntry("resource", SlackEventResources.source(CHANNEL, linked))
                .containsEntry("author", ACTOR);
        assertThat(receipt("EvHeaderUnlinked"))
                .containsEntry("resource", SlackEventResources.source(CHANNEL, unlinked))
                .containsEntry("author", null);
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

    private byte[] channelEvent(String eventId, String type, String channelId) {
        return mapper.writeValueAsBytes(
                mapper.readTree("""
                {"type":"event_callback","team_id":"%s","event_id":"%s",
                 "event":{"type":"%s","channel":"%s","user":"UHEPHAESTUS","event_ts":"%s"}}
                """.formatted(TEAM, eventId, type, channelId, SlackTs.ofInstant(Instant.now()))));
    }

    /** The receiver as the webhook pipeline calls it after it verified the signature. */
    private void accept(byte[] body) {
        receive(receiver, body);
    }

    private Reception receive(ProviderEventReceiver receiver, byte[] body) {
        var subjects = new SlackSubjectKeyDeriver();
        var payload = mapper.readTree(body);
        return receiver.receive(IntegrationKind.SLACK, subjects.read(payload), subjects.deriveDedupKey(body), body);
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

    private void insertReceipt(long workspace, String eventId, String state, String source, boolean producer) {
        jdbc.update(
                """
                INSERT INTO provider_event
                  (workspace_id, provider, subject, scope_key, delivery_key, producer, about, author, payload, state, attempt, failures,
                   lease_epoch, ended_at)
                VALUES (?, 'slack', 'slack.TMENTOR.UASKER.message_im', ?, ?, ?, ARRAY[CAST(? AS text)], ?, '{}', ?, 0, 0, 0,
                        CASE WHEN ? = 'QUEUED' THEN NULL ELSE now() END)
                """,
                workspace,
                workspace + ":slack.TMENTOR.UASKER",
                "slack-" + eventId,
                producer ? Producer.MENTOR.name() : null,
                SlackEventResources.source(CHANNEL, source),
                ACTOR,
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

    private Map<String, @Nullable Object> receipt(String eventId) {
        return jdbc.queryForMap(
                "SELECT about[1] AS resource, author FROM provider_event WHERE workspace_id = ? AND delivery_key = ?",
                workspaceId,
                "slack-" + eventId);
    }

    private @Nullable String producer(String eventId) {
        return jdbc.queryForObject(
                "SELECT producer FROM provider_event WHERE workspace_id = ? AND delivery_key = ?",
                String.class,
                workspaceId,
                "slack-" + eventId);
    }
}
