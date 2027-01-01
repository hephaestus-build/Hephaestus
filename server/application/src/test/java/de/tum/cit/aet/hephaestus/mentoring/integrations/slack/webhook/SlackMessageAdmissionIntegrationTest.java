package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.actions.action.ActionRequest;
import de.tum.cit.aet.hephaestus.actions.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.actions.action.AgentActions;
import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.actions.action.RestoreScope;
import de.tum.cit.aet.hephaestus.actions.action.SlackAnswerDeletions;
import de.tum.cit.aet.hephaestus.actions.action.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLookup;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTraceContext;
import de.tum.cit.aet.hephaestus.connections.inbox.InboxArrivals;
import de.tum.cit.aet.hephaestus.connections.inbox.InboxArrivals.Arrival;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventDispatch;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandlerResolver;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver.Reception;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver.Reception.Stored;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEventHandling;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.webhook.SlackSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackChannelMembers;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events.SlackChannelConsentGate;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events.SlackChannelErasure;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events.SlackParticipantConsentService;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.ApiWebTestClient;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Signed DMs through the real inbox. The HTTP cases run the application's own intake, whose route is the queue's. The
 * other cases run the real receiver and handoff with the personal's port stubbed: what it is told, and what the inbox
 * keeps.
 */
class SlackMessageAdmissionIntegrationTest extends AbstractWorkspaceIntegrationTest implements ServiceWorkspace {
    private static final String TEAM = "TMENTOR";
    private static final String ACTOR = "UASKER";
    private static final String CHANNEL = "DMENTOR";

    @Autowired
    private SystemSecrets signingKeys;

    private static final String signingSecret = "test-signing-key";
    private WorkFixtures.SlackApp app;

    @Autowired
    private ProviderEventHandlerResolver resolver;

    @Autowired
    private AgentActions actions;

    @Autowired
    private WebTestClient http;

    @Autowired
    private ApplicationContext context;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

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

    private ProviderEventReceiver receiver;
    private long workspaceId;
    private long connectionId;
    private long accountId;

    @BeforeEach
    void install() {
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("signed-personal-ingress"));
        workspaceId = Objects.requireNonNull(workspace.getId());
        var connection =
                ConnectionFixtures.slack(workspace.getId(), new SlackConfig(TEAM, "UHEPHAESTUS", null, "Slack", null));
        app = WorkFixtures.slackApp(workspace.getId());
        app.signWith(signingKeys, signingSecret);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connectionId =
                Objects.requireNonNull(connections.saveAndFlush(connection).getId());

        var account = accounts.saveAndFlush(new Account("personal-ingress-asker"));
        accountId = Objects.requireNonNull(account.getId());
        link(ACTOR, accountId);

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
                List.of(handoff(conversationIngestEnabled)),
                List.of());
    }

    private SlackMessageAdmission handoff(boolean conversationIngestEnabled) {
        return new SlackMessageAdmission(
                mapper,
                context.getBean(SlackAnswerDeletions.class),
                context.getBean(SlackChannelMembers.class),
                slack,
                channels,
                context.getBean(SlackMessageRepository.class),
                context.getBean(SlackThreadRepository.class),
                consent,
                participants,
                conversationIngestEnabled);
    }

    private UUID answer(String channel, String key, boolean written) {
        String lane = "slack_reply:" + UUID.randomUUID();
        var body = mapper.createObjectNode().put("turnId", UUID.randomUUID().toString());
        body.putObject("reply").put("team", TEAM).put("channel", channel).put("kind", "ANSWER");
        UUID id = actions.enqueue(new ActionRequest(
                SlackMessageAdapter.POST,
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
        var first =
                ActionTestSupport.claimLane(fixtureRows, mapper, lane, context).orElseThrow();
        if (written) assertThat(first.fence().beginWrite()).isTrue();
        return id;
    }

    private String answerKey(String source) {
        return DeliveryKeys.key(DeliveryKeys.Kind.SLACK, workspaceId, TEAM, CHANNEL, source);
    }

    private String answerState(UUID id) {
        return Objects.requireNonNull(fixtureRows.queryForObject("""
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
    void shouldKeepOneSignedThreadQuestionOnItsConnectionAndIgnoreTheBot() throws Exception {
        seedChannel("CDECISIONS", ConsentState.ACTIVE);
        String root = SlackTs.ofInstant(Instant.now().minusSeconds(1));
        String ts = SlackTs.ofInstant(Instant.now());
        var reply = message(ts).put("thread_ts", root).put("text", "<@UHEPHAESTUS> Why did we choose this approach?");
        var question = channelDelivery("EvDecision", "CDECISIONS", reply);
        send(question, signingSecret).expectStatus().isAccepted();
        send(question, signingSecret).expectStatus().isAccepted();

        assertThat(deliveries("EvDecision")).isOne();
        assertThat(fixtureRows.queryForObject(
                        "SELECT connection_id FROM provider_event WHERE workspace_id = ? AND id = ?",
                        Long.class,
                        workspaceId,
                        rowId("EvDecision")))
                .isEqualTo(connectionId);
        var stored =
                mapper.readTree(Objects.requireNonNull(payload("EvDecision"))).path("event");
        assertThat(stored.path("thread_ts").asString()).isEqualTo(root);
        assertThat(stored.path("ts").asString()).isEqualTo(ts);
        assertThat(stored.path("text").asString()).isEqualTo(reply.path("text").asString());

        var echo = reply.deepCopy().put("user", "UHEPHAESTUS").put("ts", SlackTs.ofInstant(Instant.now()));
        send(channelDelivery("EvBotReply", "CDECISIONS", echo), signingSecret)
                .expectStatus()
                .isAccepted();
        assertThat(deliveries("EvBotReply")).isZero();
    }

    @Test
    void shouldQueueASignedDmAndItsDeletion() throws Exception {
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
        assertThat(state("EvOwnDelete")).isEqualTo("QUEUED");
    }

    @Test
    void shouldKeepTheOriginalBytesOfAQueuedQuestion() throws Exception {
        String ts = SlackTs.ofInstant(Instant.now());
        byte[] question = ("\uFEFF  "
                        + new String(
                                delivery("EvOriginal", message(ts).put("text", "Grüße 👋")), StandardCharsets.UTF_8)
                        + "\n")
                .getBytes(StandardCharsets.UTF_8);
        accept(question);
        assertThat(state("EvOriginal")).isEqualTo("QUEUED");
        assertThat(payload("EvOriginal")).isEqualTo(new String(question, StandardCharsets.UTF_8));
    }

    @Test
    void shouldRollBackTheReceiptWhenTheMessageCannotBeRead() {
        var signed = delivery("EvMalformed", message(SlackTs.ofInstant(Instant.now())));
        var event = new SlackSubjectKeyDeriver().read(app.id(), mapper.readTree(signed));
        byte[] malformed = "{".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> receiver.receive(IntegrationKind.SLACK, event, "slack-EvMalformed", malformed))
                .isInstanceOf(JacksonException.class);
        assertThat(deliveries("EvMalformed")).isZero();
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
        fixtureRows.update(
                "UPDATE slack.channel SET slack_team_id = 'TOTHER' WHERE workspace_id = ? AND slack_channel_id = 'CACTIVE'",
                workspaceId);
        accept(channelDelivery("EvOtherTeam", "CACTIVE", message(SlackTs.ofInstant(Instant.now()))));
        assertThat(deliveries("EvOtherTeam")).isZero();
    }

    @Test
    void shouldStoreNoChannelMessageAndNoEditWhenItsAuthorOptedOut() throws Exception {
        seedChannel("CSHARED", ConsentState.ACTIVE);
        fixtureRows.update(
                "UPDATE slack.channel SET consent_announced_at = now() WHERE workspace_id = ? AND slack_channel_id = 'CSHARED'",
                workspaceId);
        String before = SlackTs.ofInstant(Instant.now().minusSeconds(60));
        decisions.decide(workspaceId, TEAM, ACTOR, true, Instant.now().minusSeconds(30));
        String after = SlackTs.ofInstant(Instant.now());

        accept(channelDelivery("EvRefused", "CSHARED", message(after)));
        accept(channelDelivery("EvRefusedEdit", "CSHARED", edit(before, ACTOR)));
        // Another app can post in the name of the person.
        accept(channelDelivery("EvRefusedThroughApp", "CSHARED", message(after).put("bot_id", "BOTHER")));
        accept(channelDelivery("EvOther", "CSHARED", message(after).put("user", "UOTHER")));
        accept(channelDelivery("EvOtherEdit", "CSHARED", edit(before, "UOTHER")));
        accept(channelDelivery("EvDeleted", "CSHARED", deletion(before)));
        accept(delivery("EvOwnDm", message(after)));

        for (String refused : List.of("EvRefused", "EvRefusedEdit", "EvRefusedThroughApp"))
            assertThat(deliveries(refused)).as(refused).isZero();
        for (String kept : List.of("EvOther", "EvOtherEdit", "EvDeleted", "EvOwnDm"))
            assertThat(deliveries(kept)).as(kept).isOne();
    }

    @Test
    void shouldStoreAnEditOfAnEarlierMessageWhenItsAuthorAllowsTheirMessagesAgain() throws Exception {
        seedChannel("CAGAIN", ConsentState.ACTIVE);
        String before = SlackTs.ofInstant(Instant.now().minusSeconds(60));
        decisions.decide(workspaceId, TEAM, ACTOR, false, Instant.now().minusSeconds(30));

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
                transactions, fixtureRows, () -> optOut(ACTOR, Instant.now().minusSeconds(30)));

        // The webhook answers 503 for a database failure, and Slack sends the delivery again.
        var refused = CompletableFuture.runAsync(OrganizationJobs.capture(() -> accept(event)));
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
                fixtureRows,
                () -> assertThat(arrive("EvStoring", "CSTORING", event)).isTrue());

        var withdrawn = CompletableFuture.runAsync(OrganizationJobs.capture(
                () -> transactions.executeWithoutResult(status -> optOut(ACTOR, Instant.now()))));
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
                new Arrival(
                        workspaceId,
                        IntegrationKind.SLACK,
                        "slack." + TEAM + "." + channelId + ".message",
                        app.id() + ":slack-" + eventId,
                        false,
                        new ProviderEvent.Details(
                                app.serverId(), "https://slack.com", null, List.of(), Map.of(), connectionId),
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
                fixtureRows,
                () -> fixtureRows.update(
                        "UPDATE slack.channel SET consent_state = 'PAUSED'"
                                + " WHERE workspace_id = ? AND slack_channel_id = 'CPAUSING'",
                        workspaceId));

        // The webhook answers 503 for a database failure, and Slack sends the delivery again.
        var refused = CompletableFuture.runAsync(OrganizationJobs.capture(() -> accept(event)));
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
                fixtureRows,
                () -> assertThat(arrive("EvRevoking", "CREVOKING", event)).isTrue());

        var revoked = CompletableFuture.runAsync(
                OrganizationJobs.capture(() -> channelErasure.erase(workspaceId, "CREVOKING", Instant.now())));
        storing.commitAfter(revoked, () -> assertThat(revoked).isNotDone());
        revoked.get(20, TimeUnit.SECONDS);

        assertThat(deliveries("EvRevoking")).isZero();
    }

    @Test
    void shouldKeepOnlyWhichMessageWasDeletedInAChannelThatOnceHadConsent() throws Exception {
        String ts = SlackTs.ofInstant(Instant.now());
        seedChannel("CONCE", ConsentState.PAUSED);
        fixtureRows.update(
                "UPDATE slack.channel SET consent_announced_at = now() WHERE workspace_id = ? AND slack_channel_id = 'CONCE'",
                workspaceId);
        seedChannel("CNEVER", ConsentState.PENDING);

        accept(channelDelivery("EvOnceDelete", "CONCE", deletion(ts)));
        accept(channelDelivery("EvNeverDelete", "CNEVER", deletion(ts)));

        var expected = mapper.readTree("""
            {"team_id":"TMENTOR","event":{"type":"message","subtype":"message_deleted",
             "channel":"CONCE","deleted_ts":"%s"}}
            """.formatted(ts));
        assertThat(mapper.readTree(Objects.requireNonNull(payload("EvOnceDelete"))))
                .isEqualTo(expected);
        assertThat(fixtureRows.queryForObject(
                        "SELECT payload FROM provider_event WHERE workspace_id = ? AND id = ?",
                        byte[].class,
                        workspaceId,
                        rowId("EvOnceDelete")))
                .isEqualTo(mapper.writeValueAsBytes(expected));
        assertThat(deliveries("EvNeverDelete")).isZero();
    }

    /** The personal hears of the deleted question too: its own copy holds the same words. */
    @Test
    void shouldTakeAndHandleOnlyTheDeletionsOfASuspendedWorkspaceWhoseTokenIsRefused() throws Exception {
        String ts = SlackTs.ofInstant(Instant.now());
        accept(delivery("EvAsked", message(ts)));
        for (String channelId : List.of("CKEPT", "CGONE")) {
            seedChannel(channelId, ConsentState.ACTIVE);
            new SlackThreadTestSupport(fixtureRows)
                    .seedMessage(workspaceId, TEAM, channelId, ts, null, "private words");
        }
        String root = SlackTs.ofInstant(Instant.now().minusSeconds(1));
        new SlackThreadTestSupport(fixtureRows)
                .seedMessage(workspaceId, TEAM, "CKEPT", root, null, "private words of a root");
        fixtureRows.update("UPDATE slack.channel SET consent_announced_at = now() WHERE workspace_id = ?", workspaceId);
        accept(channelDelivery("EvWaitsForTheResume", "CGONE", message(SlackTs.ofInstant(Instant.now()))));
        assertThat(state("EvWaitsForTheResume")).isEqualTo("QUEUED");
        problems.report(connectionId, workspaceId, ConnectionProblemType.CREDENTIAL_REFUSED, false);
        fixtureRows.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspaceId);
        String later = SlackTs.ofInstant(Instant.now());

        accept(delivery("EvNewWhileSuspended", message(later)));
        accept(channelDelivery("EvNewInChannel", "CKEPT", message(later)));
        accept(delivery("EvDmDeleted", deletion(ts)));
        accept(channelDelivery("EvMessageDeleted", "CKEPT", deletion(ts)));
        // Slack sends this deletion as a change. The signed route makes a deletion of it.
        send(channelDelivery("EvRootDeleted", "CKEPT", deletionOfARootWithReplies(root)), signingSecret)
                .expectStatus()
                .isAccepted();
        accept(channelEvent("EvChannelDeleted", "channel_deleted", "CGONE"));
        assertThat(deliveries("EvNewWhileSuspended")).isZero();
        assertThat(deliveries("EvNewInChannel")).isZero();
        handleQueued(4);

        assertThat(state("EvDmDeleted")).isEqualTo("DONE");
        assertThat(state("EvMessageDeleted")).isEqualTo("DONE");
        assertThat(state("EvRootDeleted")).isEqualTo("DONE");
        assertThat(deliveries("EvWaitsForTheResume")).isZero();
        assertThat(fixtureRows.queryForList(
                        "SELECT text FROM slack.message WHERE workspace_id = ? AND text IS NOT NULL",
                        String.class,
                        workspaceId))
                .isEmpty();
        assertThat(fixtureRows.queryForObject(
                        "SELECT consent_state FROM slack.channel WHERE workspace_id = ? AND slack_channel_id = 'CGONE'",
                        String.class,
                        workspaceId))
                .isEqualTo("REVOKED");
    }

    /** The app joined the channel before the suspension. Its join would list the channel that Slack deleted since. */
    @Test
    void shouldListNoDeletedChannelWhenTheJoinOfTheAppStillWaits() throws Exception {
        seedChannel("CREVOKED", ConsentState.REVOKED);
        for (String channelId : List.of("CNEVERLISTED", "CREVOKED"))
            accept(channelEvent("EvJoined" + channelId, "member_joined_channel", channelId));
        fixtureRows.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspaceId);
        for (String channelId : List.of("CNEVERLISTED", "CREVOKED")) {
            assertThat(state("EvJoined" + channelId)).isEqualTo("QUEUED");
            accept(channelEvent("EvDeleted" + channelId, "channel_deleted", channelId));
        }

        handleQueued(2);
        fixtureRows.update("UPDATE workspace SET status = 'ACTIVE' WHERE id = ?", workspaceId);
        handleQueued(0);

        assertThat(deliveries("EvJoinedCNEVERLISTED")).isZero();
        assertThat(deliveries("EvJoinedCREVOKED")).isZero();
        assertThat(fixtureRows.queryForList(
                        "SELECT slack_channel_id || ' ' || consent_state FROM slack.channel"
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
        var listing = HeldTransaction.holdIn(transactions, fixtureRows, () -> {
            fixtureRows.queryForList(
                    "SELECT id FROM connection WHERE workspace_id=? AND id = ? FOR UPDATE", workspaceId, connectionId);
            fixtureRows.queryForList(
                    "SELECT id FROM provider_event WHERE workspace_id=? AND id = ? FOR KEY SHARE",
                    workspaceId,
                    rowId("EvJoined"));
            seedChannel("CJOINING", ConsentState.PENDING);
        });

        var deleted = CompletableFuture.runAsync(OrganizationJobs.capture(() -> handleQueued(1)));
        listing.commitAfter(deleted, () -> assertThat(deleted).isNotDone());
        deleted.get(20, TimeUnit.SECONDS);

        assertThat(deliveries("EvJoined")).isZero();
        assertThat(fixtureRows.queryForObject(
                        "SELECT consent_state FROM slack.channel WHERE workspace_id = ? AND slack_channel_id = 'CJOINING'",
                        String.class,
                        workspaceId))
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
        new SlackThreadTestSupport(fixtureRows, connectionId).seedChannel(workspaceId, TEAM, channelId, state.name());
    }

    private byte[] channelDelivery(String eventId, String channelId, ObjectNode event) {
        var envelope = (ObjectNode) mapper.readTree(delivery(eventId, event));
        ((ObjectNode) envelope.path("event")).put("channel", channelId).put("channel_type", "channel");
        return mapper.writeValueAsBytes(envelope);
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

    private ObjectNode deletionOfARootWithReplies(String rootTs) {
        var change = mapper.createObjectNode()
                .put("subtype", "message_changed")
                .put("event_ts", SlackTs.ofInstant(Instant.now()));
        change.set("previous_message", message(rootTs).put("thread_ts", rootTs));
        change.set(
                "message",
                message(rootTs)
                        .put("subtype", "tombstone")
                        .put("thread_ts", rootTs)
                        .put("user", "USLACKBOT")
                        .put("text", "This message was deleted."));
        return change;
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

    private WebTestClient.ResponseSpec send(byte[] original, String secret) throws GeneralSecurityException {
        var envelope = (ObjectNode) mapper.readTree(original);
        byte[] body = mapper.writeValueAsBytes(envelope.put("api_app_id", app.nativeId()));
        String ts = Long.toString(Instant.now().getEpochSecond());
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        mac.update(("v0:" + ts + ":").getBytes(StandardCharsets.UTF_8));
        return http.post()
                .uri(ApiWebTestClient.root(context, app.path()))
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
        return receiver.receive(
                IntegrationKind.SLACK,
                subjects.read(app.id(), payload),
                app.id() + ":" + subjects.deriveDedupKey(body),
                body);
    }

    private long deliveries(String eventId) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT count(*) FROM provider_event WHERE workspace_id = ? AND delivery_key = ?",
                Long.class,
                workspaceId,
                app.id() + ":slack-" + eventId));
    }

    private long rowId(String eventId) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT id FROM provider_event WHERE workspace_id = ? AND delivery_key = ?",
                Long.class,
                workspaceId,
                app.id() + ":slack-" + eventId));
    }

    private @Nullable String state(String eventId) {
        return fixtureRows.queryForObject(
                "SELECT state FROM provider_event WHERE workspace_id = ? AND delivery_key = ?",
                String.class,
                workspaceId,
                app.id() + ":slack-" + eventId);
    }

    private @Nullable String payload(String eventId) {
        return fixtureRows.queryForObject(
                "SELECT convert_from(payload, 'UTF8') FROM provider_event WHERE workspace_id = ? AND delivery_key = ?",
                String.class,
                workspaceId,
                app.id() + ":slack-" + eventId);
    }

    @Override
    public long serviceWorkspaceId() {
        return workspaceId;
    }
}
