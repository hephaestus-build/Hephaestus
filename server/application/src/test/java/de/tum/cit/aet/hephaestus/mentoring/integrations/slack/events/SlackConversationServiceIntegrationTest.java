package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.operator.OperatorStatementQuery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.actions.action.ActionRevisions;
import de.tum.cit.aet.hephaestus.actions.action.ActionState;
import de.tum.cit.aet.hephaestus.actions.action.AgentActions;
import de.tum.cit.aet.hephaestus.actions.egress.EgressGuards;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.inbox.InboxArrivals;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventConsumerProperties;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventDispatch;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventErrorHandler;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandlerResolver;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEventHandling;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackCalls;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.client.LocalSlack;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.credential.SlackGrants;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.webhook.SlackSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.mentoring.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationRejectedException;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationSlackMessages;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationSlackReplies;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationTimeline;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationTurnClaims;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationTurnRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentoring.conversation.turn.ConversationAdmission;
import de.tum.cit.aet.hephaestus.mentoring.conversation.turn.ConversationRefusal;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackNoticeActions;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackInteractiveReplyAdapter;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackMembershipUnavailableException;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.metrics.SlackMetrics;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.retention.SlackDataEraser;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.webhook.SlackConversationDmMessageHandler;
import de.tum.cit.aet.hephaestus.mentoring.spi.ConversationReadinessQuery;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** What the developer does in their Slack DM with Hephaestus, and the ledger rows it writes. */
class SlackConversationServiceIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private ConversationTurnClaims claims;

    private static final String TEAM = "T1";
    private static final String OTHER_TEAM = "T2";
    private static final String CHANNEL = "D9";
    private static final String SLACK_USER = "U1";
    private static final String FULL_MEMBER = """
            {"ok":true,"user":{"id":"U1","team_id":"T1","deleted":false,"is_restricted":false,
            "is_ultra_restricted":false,"is_bot":false,"is_app_user":false}}
            """;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private MessageTeams teams;

    @Autowired
    private MessageHistory history;

    @Autowired
    private ConnectionLocks locks;

    @Autowired
    private CredentialBundleConverter credentialConverter;

    @Autowired
    private ConversationRepository conversationRepository;

    @Autowired
    private ConversationEntryService entries;

    @Autowired
    private ConversationSlackMessages messages;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationTimeline timeline;

    @Autowired
    private OperatorStatementQuery operator;

    @Autowired
    private ConversationEntryRepository entryRepository;

    @Autowired
    private ConversationTurnRepository turnRepository;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private ConnectionProblemRecorder problems;

    @Autowired
    private SlackDataEraser eraser;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ProviderEventStore providerEvents;

    @Autowired
    private StoredEvents storedEvents;

    @Autowired
    private WorkspaceLocks workspaceLocks;

    @Autowired
    private ProviderEventHandlerResolver resolver;

    @Autowired
    private ProviderEventDispatch inbox;

    @Autowired
    private ProviderEventErrorHandler inboxFailures;

    @Autowired
    private ProviderEventConsumerProperties consumerProperties;

    @Autowired
    private AgentActions actions;

    @Autowired
    private ActionRevisions revisions;

    @Autowired
    private GitProviderRegistry registry;

    @Autowired
    private ObjectMapper mapper;

    private final MockWebServer slackApi = new MockWebServer();
    private final AtomicReference<MockResponse> membership = new AtomicReference<>(slackJson(FULL_MEMBER));
    private final ConcurrentLinkedQueue<MockResponse> lookupResponses = new ConcurrentLinkedQueue<>();
    /** What another server does while Slack answers the next membership lookup. */
    private final AtomicReference<Runnable> duringLookup = new AtomicReference<>(() -> {});

    private final ConcurrentLinkedQueue<String> ephemeralReplies = new ConcurrentLinkedQueue<>();
    private final AtomicReference<MockResponse> ephemeralResponse =
            new AtomicReference<>(slackJson("{\"ok\":true,\"message_ts\":\"101.1\"}"));
    private final SimpleMeterRegistry slackMeters = new SimpleMeterRegistry();
    private final SlackConversationIdentityResolver identities = mock(SlackConversationIdentityResolver.class);
    private final ConversationReadinessQuery readiness = mock(ConversationReadinessQuery.class);
    private final ConversationAdmission admission = mock(ConversationAdmission.class);

    private Workspace workspace;
    private Workspace otherWorkspace;
    private long developerId;
    private SlackCalls slackCalls;
    private SlackMessageService slack;
    private SlackConversationService service;

    @BeforeEach
    void setUpSlack() throws IOException {
        slackApi.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                String path = request.getUrl().encodedPath();
                String auth = request.getHeaders().get("Authorization");
                if ("/api/auth.test".equals(path)) {
                    return slackJson("{\"ok\":true,\"team_id\":\"T1\",\"user_id\":\"UBOT\"}");
                }
                if ("/api/chat.postEphemeral".equals(path) && ("Bearer xoxb-test-" + TEAM).equals(auth)) {
                    var body = Objects.requireNonNull(request.getBody()).utf8();
                    ephemeralReplies.add(URLDecoder.decode(body, StandardCharsets.UTF_8));
                    return ephemeralResponse.get();
                }
                if (!"/api/users.info".equals(path)) {
                    return new MockResponse.Builder().code(404).build();
                }
                if (("Bearer xoxb-test-" + TEAM).equals(auth)) {
                    duringLookup.getAndSet(() -> {}).run();
                    var next = lookupResponses.poll();
                    return next == null ? membership.get() : next;
                }
                if (("Bearer xoxb-test-" + OTHER_TEAM).equals(auth))
                    return slackJson(FULL_MEMBER.replace(TEAM, OTHER_TEAM));
                return slackJson("{\"ok\":false,\"error\":\"invalid_auth\"}");
            }
        });
        slackApi.start();
        var grants = mock(SlackGrants.class);
        slackCalls = LocalSlack.calls(slackApi, grants);
        slack = new SlackMessageService(grants, slackCalls, EgressGuards.open(), new SlackMetrics(slackMeters));

        User developer = persistUser("slack-ask-developer");
        developerId = accountId(developer);
        workspace = createWorkspace("slack-ask", "Slack Hephaestus", "slack-ask", AccountType.ORG, developer);
        otherWorkspace =
                createWorkspace("slack-ask-2", "Slack Hephaestus 2", "slack-ask-2", AccountType.ORG, developer);
        for (Workspace each : List.of(workspace, otherWorkspace)) {
            String team = each.getId().equals(workspace.getId()) ? TEAM : OTHER_TEAM;
            Connection slackConnection =
                    new Connection(each.getId(), IntegrationKind.SLACK, new SlackConfig(team, "Slack", null));
            ConnectionFixtures.reachState(slackConnection, ConnectionState.ACTIVE);
            connectionRepository.save(slackConnection);
            var grant = new MessageGrant(each.getId(), slackConnection.getId(), team, 1L, ConnectionPurpose.WORK, null);
            when(grants.find(each.getId())).thenReturn(Optional.of(grant));
            when(grants.token(grant)).thenReturn(new BearerToken("xoxb-test-" + team, null));
            when(identities.resolveActiveAccountId(each.getId(), team, SLACK_USER))
                    .thenReturn(Optional.of(developerId));
            when(readiness.isReady(each.getId())).thenReturn(true);
            when(admission.refusal(each.getId(), developerId)).thenReturn(Optional.empty());
        }
        service = new SlackConversationService(
                new SlackConversationWrites(teams, history, locks, workspaceLocks, storedEvents, transactionTemplate),
                slack,
                new SlackInteractiveReplyAdapter(slack),
                new SlackNoticeActions(actions, revisions, mapper, registry, mock(ConversationSlackReplies.class)),
                identities,
                new KeywordSlackConversationInputGuard(operator),
                readiness,
                admission,
                conversations,
                entries,
                turns,
                timeline);
    }

    @AfterEach
    void closeSlack() throws Exception {
        ((AutoCloseable) slackCalls).close();
        slackApi.close();
        slackMeters.close();
    }

    private static MockResponse slackJson(String body) {
        return new MockResponse.Builder()
                .addHeader("Content-Type", "application/json")
                .body(body)
                .build();
    }

    private void assertNotice(String messageTs, @Nullable String threadTs, String text, boolean linkAccount) {
        assertNoticeFor(messageTs, threadTs, text, linkAccount);
    }

    /** The one support reply to the message, also when it answers an edit. */
    private void assertPointedToHelp(String text) {
        assertNoticeFor("100.1:support", null, text, false);
        assertThat(countNotices()).isOne();
    }

    private int countNotices() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM agent_action WHERE workspace_id = ? AND kind = 'SLACK_NOTICE'",
                Integer.class,
                workspace.getId()));
    }

    private String noticeDeliveryKey() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT delivery_key FROM agent_action WHERE workspace_id = ? AND kind = 'SLACK_NOTICE'",
                String.class,
                workspace.getId()));
    }

    /** Ends the one notice as the outbox does, first with its claim. */
    private void endNotice(ActionState state) {
        String notice = " WHERE workspace_id = ? AND kind = 'SLACK_NOTICE'";
        assertThat(jdbc.update(
                        "UPDATE agent_action SET state = 'EXECUTING', lease_epoch = lease_epoch + 1, attempts = attempts + 1,"
                                + " leased_until = now() + interval '1 minute'" + notice,
                        workspace.getId()))
                .isOne();
        assertThat(jdbc.update(
                        "UPDATE agent_action SET state = ?, seen = CASE ? WHEN 'DONE' THEN wanted WHEN 'UNCERTAIN' THEN 'UNKNOWN' ELSE seen END,"
                                + " stop_reason = ?, payload = NULL, leased_until = NULL, ended_at = now()" + notice,
                        state.name(),
                        state.name(),
                        switch (state) {
                            case DONE -> "COMPLETED";
                            case UNCERTAIN -> "WRITE_UNCONFIRMED";
                            case CANCELLED -> "SILENCED";
                            default -> "REJECTED";
                        },
                        workspace.getId()))
                .isOne();
    }

    private void assertNoticeFor(String source, @Nullable String threadTs, String text, boolean linkAccount) {
        String key = "slack_notice:" + workspace.getId() + ":" + TEAM + ":" + CHANNEL + ":" + source;
        var rows = jdbc.queryForList(
                "SELECT kind,state,payload->>'channelId' AS channel,native_recipient->>'subject' AS recipient,payload->>'threadTs' AS thread,payload->>'text' AS text,payload->>'linkAccount' AS link FROM agent_action WHERE workspace_id=? AND idempotency_key=?",
                workspace.getId(),
                key);
        assertThat(rows).hasSize(1);
        var row = rows.getFirst();
        assertThat(row)
                .containsEntry("kind", "SLACK_NOTICE")
                .containsEntry("state", "ADMITTED")
                .containsEntry("channel", CHANNEL)
                .containsEntry("recipient", SLACK_USER)
                .containsEntry("thread", threadTs)
                .containsEntry("text", text)
                .containsEntry("link", Boolean.toString(linkAccount));
    }

    private Conversation main() {
        return conversationRepository.findMain(workspace.getId(), developerId).orElseThrow();
    }

    private ConversationEntry question(String ts) {
        return entryRepository
                .findByWorkspaceIdAndRequestId(workspace.getId(), "slack:T1:D9:" + ts)
                .orElseThrow();
    }

    private Optional<ConversationEntry> maybeQuestion(String ts) {
        return entryRepository.findByWorkspaceIdAndRequestId(workspace.getId(), "slack:T1:D9:" + ts);
    }

    /** Nothing of the DM reached the ledger: no conversation, no question. */
    private void assertNothingStored(String ts) {
        assertThat(conversationRepository.findMain(workspace.getId(), developerId))
                .isEmpty();
        assertThat(maybeQuestion(ts)).isEmpty();
        assertThat(turnRepository.findByWorkspaceIdAndRequestId(
                        workspace.getId(), SlackConversationService.requestId(TEAM, CHANNEL, ts)))
                .isEmpty();
    }

    private ConversationTurn turnOf(ConversationEntry question) {
        return turnRepository
                .findById(Objects.requireNonNull(question.getTurnId()))
                .orElseThrow();
    }

    /** Runs the main conversation's turn to an answer that Slack shows at {@code ts}. */
    private ConversationEntry answerPostedAt(String ts) {
        ConversationTurn running = claims.claimNext().orElseThrow();
        ObjectNode pi = ConversationLedgerFixtures.answer("a1b2c3d4", "Your reviews are quick.");
        turns.end(
                running.getWorkspaceId(),
                running.getId(),
                running.getAttempt(),
                Objects.requireNonNull(running.getRunId()),
                new ConversationTurnService.Ending(ConversationTurn.Status.DONE, List.of(pi), null));
        UUID answerId = Objects.requireNonNull(turns.findAnswer(workspace.getId(), running.getId())
                .orElseThrow()
                .answerEntryId());
        messages.link(workspace.getId(), answerId, ts);
        return entryRepository.findById(answerId).orElseThrow();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldStoreAQuestionWhenTheFullMemberWritesATopLevelDm(boolean includesDeleted) {
        if (!includesDeleted) membership.set(slackJson(FULL_MEMBER.replace("\"deleted\":false,", "")));
        var claimed = claimedDm();
        dispatchDm(claimed);
        assertThat(providerEvents.complete(claimed.id(), claimed.leaseEpoch())).isTrue();

        Conversation main = main();
        assertThat(main.getSlackTeamId()).isEqualTo(TEAM);
        assertThat(main.getSlackUserId()).isEqualTo(SLACK_USER);
        assertThat(main.getSlackChannelId()).isEqualTo(CHANNEL);
        ConversationEntry question = question("100.1");
        assertThat(question.getConversationId()).isEqualTo(main.getId());
        assertThat(question.getKind()).isEqualTo(ConversationEntry.Kind.USER);
        assertThat(question.getSurface()).isEqualTo(ConversationEntry.Surface.SLACK);
        assertThat(question.getSlackTs()).isEqualTo("100.1");
        assertThat(question.getText()).isEqualTo("How is my review practice?");
        ConversationTurn turn = turnOf(question);
        assertThat(turn.getStatus()).isEqualTo(ConversationTurn.Status.QUEUED);
        assertThat(turn.getSurface()).isEqualTo(ConversationTurn.Surface.SLACK);
        assertThat(ephemeralReplies).isEmpty();
        assertLookup("confirmed", "none", 1);
    }

    @Test
    void shouldStoreOneQuestionWhenSlackDeliversTheSameDmTwice() {
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("How is my review practice?", "100.1", "100.1"),
                EventSteps.untracked());
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("How is my review practice?", "100.1", "100.1"),
                EventSteps.untracked());

        ConversationEntry question = question("100.1");
        assertThat(turnRepository.findByWorkspaceIdAndRequestId(workspace.getId(), "slack:T1:D9:100.1"))
                .hasValueSatisfying(turn -> assertThat(turn.getId()).isEqualTo(question.getTurnId()));
        assertThat(entryRepository.findMaxSeqByWorkspaceIdAndConversationId(workspace.getId(), main().getId()))
                .isEqualTo(question.getSeq());
    }

    @Test
    void shouldStoreOneQuestionThatHadAFileWhenSlackDeliversTheDmTwice() {
        var message = new SlackConversationService.DirectMessage("What is wrong here?", "100.1", "100.1", true);

        service.handleDm(TEAM, CHANNEL, SLACK_USER, message, EventSteps.untracked());
        service.handleDm(TEAM, CHANNEL, SLACK_USER, message, EventSteps.untracked());

        ConversationEntry question = question("100.1");
        assertThat(question.getText()).isEqualTo("What is wrong here?");
        assertThat(turnOf(question).isWithFile()).isTrue();
        assertThat(entryRepository.findMaxSeqByWorkspaceIdAndConversationId(workspace.getId(), main().getId()))
                .isEqualTo(question.getSeq());
        assertThat(countNotices()).isZero();
    }

    @Test
    void shouldSayOnceWhatHephaestusCanDoWhenTheDmHasOnlyAFile() {
        var message = new SlackConversationService.DirectMessage("", "100.1", "100.1", true);

        service.handleDm(TEAM, CHANNEL, SLACK_USER, message, EventSteps.untracked());
        service.handleDm(TEAM, CHANNEL, SLACK_USER, message, EventSteps.untracked());

        assertNotice("100.1", null, SlackConversationService.FILE_ONLY, false);
        assertThat(countNotices()).isOne();
        assertNothingStored("100.1");
    }

    @ParameterizedTest
    @EnumSource(ConversationRefusal.class)
    void shouldGiveTheRefusalWhenAMemberWhoGetsNoAnswerSendsOnlyAFile(ConversationRefusal refusal) {
        when(admission.refusal(workspace.getId(), developerId)).thenReturn(Optional.of(refusal));

        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("", "100.1", "100.1", true),
                EventSteps.untracked());

        assertNotice("100.1", null, refusal.userMessage(), false);
        assertNothingStored("100.1");
    }

    /** Slack can leave the list of files out. The subtype still says that the message has one. */
    @ParameterizedTest
    @ValueSource(strings = {",\"files\":[{\"id\":\"F1\"}]", ""})
    void shouldStoreTheQuestionOfADmWithAFileWhenSlackListsTheFileOrNot(String files) {
        handleNext(storedMessageEvent("slack.T1.U1.message_im", "\"subtype\":\"file_share\"," + QUESTION + files));

        ConversationEntry question = question("100.1");
        assertThat(question.getText()).isEqualTo("How is my review practice?");
        assertThat(turnOf(question).isWithFile()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {",\"files\":[{\"id\":\"F1\"}]", ""})
    void shouldSayWhatHephaestusCanDoWhenTheSlackEventHasAFileAndNoWords(String files) {
        handleNext(storedMessageEvent(
                "slack.T1.U1.message_im",
                "\"subtype\":\"file_share\",\"user\":\"U1\",\"text\":\"\",\"ts\":\"100.1\"" + files));

        assertNotice("100.1", null, SlackConversationService.FILE_ONLY, false);
        assertNothingStored("100.1");
    }

    @Test
    void shouldNeitherStoreNorAnswerADmWithAFileThatABotSent() {
        handleNext(storedMessageEvent(
                "slack.T1.U1.message_im", "\"subtype\":\"file_share\",\"bot_id\":\"B1\"," + QUESTION));

        assertNothingStored("100.1");
        assertThat(countNotices()).isZero();
    }

    private ProviderEventStore.Claimed claimedDm() {
        byte[] payload = """
                {"team_id":"T1","event":{"type":"message","channel_type":"im","channel":"D9",
                 "user":"U1","text":"How is my review practice?","ts":"100.1"}}
                """.getBytes(StandardCharsets.UTF_8);
        var arrival = new InboxArrivals.Arrival(
                workspace.getId(),
                IntegrationKind.SLACK,
                "slack.T1.D9.message_im",
                "slack-notice-" + UUID.randomUUID(),
                false,
                ProviderEvents.details(),
                payload);
        assertThat(providerEvents.store(List.of(arrival))).isOne();
        return StoredEventHandling.claim(providerEvents, resolver, Duration.ofMinutes(2))
                .orElseThrow();
    }

    private void dispatchDm(ProviderEventStore.Claimed claimed) {
        var handler = new SlackConversationDmMessageHandler(service, storedEvents, mapper);
        assertThat(StoredEventHandling.dispatch(inbox, claimed, handler, mapper, transactionTemplate))
                .isFalse();
    }

    private long storedMessageEvent(String subject, String event) {
        String delivery = "slack-" + UUID.randomUUID();
        var verified = new SlackSubjectKeyDeriver()
                .read(mapper.readTree(
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"channel_type\":\"im\",\"channel\":\"D9\","
                                + event + "}}"));
        assertThat(verified.subject()).isEqualTo(subject);
        byte[] payload =
                ("{\"team_id\":\"T1\",\"event\":{\"type\":\"message\",\"channel_type\":\"im\",\"channel\":\"D9\","
                                + event + "}}")
                        .getBytes(StandardCharsets.UTF_8);
        assertThat(providerEvents.store(List.of(new InboxArrivals.Arrival(
                        workspace.getId(),
                        IntegrationKind.SLACK,
                        verified.subject(),
                        delivery,
                        verified.onlyRemoves(),
                        new ProviderEvent.Details(
                                null,
                                null,
                                verified.about(),
                                Map.of(),
                                activeConnection().getId()),
                        payload))))
                .isOne();
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT id FROM provider_event WHERE delivery_key = ?", Long.class, delivery));
    }

    private Connection activeConnection() {
        return connectionRepository
                .findActive(workspace.getId(), IntegrationKind.SLACK)
                .orElseThrow();
    }

    private void markTokenRefused(boolean refused) {
        problems.report(
                activeConnection().getId(),
                workspace.getId(),
                ConnectionProblemType.CREDENTIAL_REFUSED, /* recovered */
                !refused);
    }

    private ProviderEventStore.Claimed claimNext() {
        return StoredEventHandling.claim(providerEvents, resolver, Duration.ofMinutes(2))
                .orElseThrow();
    }

    private void assertPayloadIsGone(long event) {
        assertThat(jdbc.queryForMap(
                        "SELECT state, octet_length(payload) AS bytes FROM provider_event WHERE id = ?", event))
                .containsEntry("state", "DONE")
                .containsEntry("bytes", 0);
    }

    private static final String QUESTION = "\"user\":\"U1\",\"text\":\"How is my review practice?\",\"ts\":\"100.1\"";
    private static final String DELETION = "\"subtype\":\"message_deleted\",\"ts\":\"100.9\",\"deleted_ts\":\"100.1\"";

    private static String changed(String text, String at) {
        return "\"subtype\":\"message_changed\",\"ts\":\"%s\",\"message\":{\"user\":\"U1\",\"text\":\"%s\",\"ts\":\"100.1\"%s}"
                .formatted(at, text, "100.8".equals(at) ? "" : ",\"edited\":{\"user\":\"U1\",\"ts\":\"" + at + "\"}");
    }

    private long storedEdit(String text, String at) {
        return storedMessageEvent("slack.T1.U1.message_im", changed(text, at));
    }

    /** The question is tried once while Slack refuses the token. {@code meanwhile} happens during the attempt. */
    private long questionThatWaitsForANewToken(Runnable meanwhile) {
        long question = storedMessageEvent("slack.T1.U1.message_im", QUESTION);
        membership.set(slackJson("{\"ok\":false,\"error\":\"token_revoked\"}"));
        markTokenRefused(true);
        var first = claimNext();
        assertThat(first.id()).isEqualTo(question);
        duringLookup.set(meanwhile);
        failMembershipLookup(first);
        return question;
    }

    private void makeTheEditWait(long edit) {
        var claimed = claimNext();
        assertThat(claimed.id()).isEqualTo(edit);
        assertThatThrownBy(() -> dispatchDm(claimed))
                .hasMessage("The message that this edit changes is not handled yet")
                .satisfies(failure -> inboxFailures.handleFailure(claimed, failure));
    }

    private void acceptANewToken() {
        assertThat(StoredEventHandling.claim(providerEvents, resolver, Duration.ofMinutes(2)))
                .as("everything waits for the token")
                .isEmpty();
        membership.set(slackJson(FULL_MEMBER));
        markTokenRefused(false);
    }

    private void handleNext(long expected) {
        var claimed = claimNext();
        assertThat(claimed.id()).isEqualTo(expected);
        dispatchDm(claimed);
        assertThat(providerEvents.complete(claimed.id(), claimed.leaseEpoch())).isTrue();
    }

    /** Slack names the author of a new message, but not of a deletion, so the two events have different scopes. */
    @Test
    void shouldNeitherStoreNorAnswerADmThatWasDeletedWhileItWaitedForANewToken() {
        long question = questionThatWaitsForANewToken(() -> {});
        long edit = storedEdit("How is my practice?", "100.5");
        makeTheEditWait(edit);

        handleNext(storedMessageEvent("slack.T1.D9.message_im", DELETION));
        acceptANewToken();

        assertThat(StoredEventHandling.claim(providerEvents, resolver, Duration.ofMinutes(2)))
                .isEmpty();
        assertPayloadIsGone(question);
        assertPayloadIsGone(edit);
        assertNothingStored("100.1");
        assertThat(ephemeralReplies).isEmpty();
    }

    @Test
    void shouldNeitherStoreNorAnswerADmThatIsDeletedWhileTheRefusedTokenIsTried() {
        long question =
                questionThatWaitsForANewToken(() -> handleNext(storedMessageEvent("slack.T1.D9.message_im", DELETION)));

        acceptANewToken();

        assertThat(StoredEventHandling.claim(providerEvents, resolver, Duration.ofMinutes(2)))
                .isEmpty();
        assertPayloadIsGone(question);
        assertNothingStored("100.1");
        assertThat(ephemeralReplies).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldAnswerOnceTheNewestTextOfADmThatWasEditedBeforeANewToken(boolean whileTheTokenIsTried) {
        var firstEdit = new AtomicReference<Long>();
        Runnable edited = () -> firstEdit.set(storedEdit("How is my practice?", "100.5"));
        long question = questionThatWaitsForANewToken(whileTheTokenIsTried ? edited : () -> {});
        if (!whileTheTokenIsTried) edited.run();
        makeTheEditWait(firstEdit.get());
        long lastEdit = storedEdit("How are my reviews?", "100.6");
        makeTheEditWait(lastEdit);
        acceptANewToken();
        // Slack repeats the message when a reply changes its thread. That is no edit.
        long thread = storedEdit("Not an edit", "100.8");

        handleNext(question);

        assertThat(question("100.1").getText()).isEqualTo("How are my reviews?");
        assertThat(turnOf(question("100.1")).getStatus()).isEqualTo(ConversationTurn.Status.QUEUED);

        for (long later : List.of(firstEdit.get(), lastEdit, thread)) {
            handleNext(later);
            assertThat(question("100.1").getText()).isEqualTo("How are my reviews?");
        }
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM conversation_turn WHERE workspace_id = ?", Long.class, workspace.getId()))
                .isOne();
        assertThat(ephemeralReplies).isEmpty();
    }

    private static final String HELP_NEEDED = "\"user\":\"U1\",\"text\":\"I want to kill myself\",\"ts\":\"100.1\"";

    private void age(int hours) {
        jdbc.update(
                "UPDATE provider_event SET received_at = received_at - make_interval(hours => ?) WHERE workspace_id = ?",
                hours,
                workspace.getId());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 7, 700})
    void shouldPointToHelpOnceWhenADmThatWaitsForANewTokenIsEditedToSpeakOfSelfHarm(int hours) {
        long question = questionThatWaitsForANewToken(() -> {});
        long first = storedEdit("I want to kill myself", "100.5");
        makeTheEditWait(first);
        long last = storedEdit("I want to kill myself. Please help", "100.6");
        makeTheEditWait(last);
        acceptANewToken();
        age(hours);

        for (long event : List.of(question, first, last)) handleNext(event);

        assertPointedToHelp(KeywordSlackConversationInputGuard.SELF_HARM_RESPONSE);
        assertNothingStored("100.1");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 7, 700})
    void shouldPointToHelpOnceWhenADmIsTriedAgainAndThenEditedTwice(int hours) {
        long question = storedMessageEvent("slack.T1.U1.message_im", HELP_NEEDED);
        age(hours);
        var claimed = claimNext();
        dispatchDm(claimed);
        dispatchDm(claimed);
        assertThat(providerEvents.complete(question, claimed.leaseEpoch())).isTrue();
        assertPointedToHelp(KeywordSlackConversationInputGuard.SELF_HARM_RESPONSE);

        for (String at : List.of("100.5", "100.6")) {
            long edit = storedEdit("I want to kill myself, " + at, at);
            age(hours);
            handleNext(edit);
        }

        assertPointedToHelp(KeywordSlackConversationInputGuard.SELF_HARM_RESPONSE);
        assertNothingStored("100.1");
    }

    /** The newest text decides, and a deleted message has none. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldNotPointToHelpWhenALateDmWasDeletedOrEditedToSpeakOfSomethingElse(boolean deleted) {
        long question = storedMessageEvent("slack.T1.U1.message_im", HELP_NEEDED);
        long change = deleted
                ? storedMessageEvent("slack.T1.D9.message_im", DELETION)
                : storedEdit("How is my practice?", "100.5");
        age(7);

        handleNext(question);
        handleNext(change);

        assertThat(StoredEventHandling.claim(providerEvents, resolver, Duration.ofMinutes(2)))
                .isEmpty();
        assertThat(countNotices()).isZero();
        assertNothingStored("100.1");
    }

    /** The deletion has another scope than the message, so another server can handle it first. */
    @Test
    void shouldNotPointToHelpWhenTheDeletionOfALateDmIsHandledFirst() {
        long question = storedMessageEvent("slack.T1.U1.message_im", HELP_NEEDED);
        long deletion = storedMessageEvent("slack.T1.D9.message_im", DELETION);
        age(7);
        jdbc.update("UPDATE provider_event SET available_at = now() + interval '1 hour' WHERE id = ?", question);

        handleNext(deletion);

        assertPayloadIsGone(question);
        assertThat(countNotices()).isZero();
    }

    @Test
    void shouldNotPointToHelpWhenALateEditWasDeleted() {
        long question = storedMessageEvent("slack.T1.U1.message_im", QUESTION);
        handleNext(question);
        long edit = storedEdit("I want to kill myself", "100.5");
        long deletion = storedMessageEvent("slack.T1.D9.message_im", DELETION);
        age(7);

        handleNext(edit);
        handleNext(deletion);

        assertThat(countNotices()).isZero();
        assertThat(question("100.1").isRedacted()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldPointToHelpAfterANewTokenWhenSlackRefusesTheOldOne(boolean edited) {
        long event = storedMessageEvent("slack.T1.U1.message_im", edited ? QUESTION : HELP_NEEDED);
        if (edited) {
            handleNext(event);
            event = storedEdit("I want to kill myself", "100.5");
        }
        // Nobody knows of the refusal before this event.
        membership.set(slackJson("{\"ok\":false,\"error\":\"invalid_auth\"}"));
        var claimed = claimNext();
        assertThat(claimed.id()).isEqualTo(event);
        assertThatThrownBy(() -> dispatchDm(claimed))
                .isInstanceOfSatisfying(SlackMembershipUnavailableException.class, failure -> {
                    markTokenRefused(true);
                    inboxFailures.handleFailure(claimed, failure);
                });
        assertThat(countNotices()).isZero();
        acceptANewToken();
        age(7);

        handleNext(event);

        assertPointedToHelp(KeywordSlackConversationInputGuard.SELF_HARM_RESPONSE);
    }

    @ParameterizedTest
    @CsvSource({"internal_error, false", "missing_scope, false", "internal_error, true"})
    void shouldPointToHelpWithoutTheMembershipUnlessTheTokenIsRefused(String error, boolean refused) {
        membership.set(slackJson("{\"ok\":false,\"error\":\"" + error + "\"}"));
        long event = storedMessageEvent("slack.T1.U1.message_im", HELP_NEEDED);
        if (refused) {
            markTokenRefused(true);
            failMembershipLookup(claimNext());
            assertThat(countNotices()).isZero();
            markTokenRefused(false);
        }

        dispatchDm(claimRetry(event));

        assertPointedToHelp(KeywordSlackConversationInputGuard.SELF_HARM_RESPONSE);
    }

    @ParameterizedTest
    @CsvSource({"FAILED, true", "CANCELLED, true", "UNCERTAIN, false", "DONE, false"})
    void shouldPointToHelpAfterAnEditOnlyWhenNothingOfTheFirstReplyReachedSlack(ActionState ended, boolean again) {
        handleNext(storedMessageEvent("slack.T1.U1.message_im", HELP_NEEDED));
        String marker = noticeDeliveryKey();
        endNotice(ended);

        handleNext(storedEdit("I want to kill myself, please help", "100.5"));

        assertThat(countNotices()).isOne();
        assertThat(noticeDeliveryKey())
                .as("the marker by which a look finds the first notice")
                .isEqualTo(marker);
        assertThat(jdbc.queryForObject(
                        "SELECT state FROM agent_action WHERE workspace_id = ? AND kind = 'SLACK_NOTICE'",
                        String.class,
                        workspace.getId()))
                .isEqualTo(again ? "ADMITTED" : ended.name());
    }

    @Test
    void shouldNotPointToHelpWhenTheLateDmIsFromBeforeTheConnection() {
        String ts = SlackTs.ofInstant(Instant.now().minusSeconds(660));
        recordActivation(Instant.now().minusSeconds(600));
        storedMessageEvent("slack.T1.U1.message_im", HELP_NEEDED.replace("100.1", ts));
        age(7);

        dispatchDm(claimNext());

        assertThat(countNotices()).isZero();
    }

    @Test
    void shouldNotPointToHelpAfterSlackWasDisconnected() {
        storedMessageEvent("slack.T1.U1.message_im", HELP_NEEDED);
        age(7);
        var claimed = claimNext();
        transactionTemplate.executeWithoutResult(status -> disconnect());

        assertThatThrownBy(() -> dispatchDm(claimed)).hasMessage("erased-during-processing");

        assertThat(countNotices()).isZero();
    }

    @Test
    void shouldPointToHelpOnlyAfterTheResumeOfASuspendedWorkspace() {
        long question = storedMessageEvent("slack.T1.U1.message_im", HELP_NEEDED);
        age(7);
        var claimed = claimNext();
        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspace.getId());

        assertThatThrownBy(() -> dispatchDm(claimed))
                .isInstanceOfSatisfying(
                        ConnectionEndedException.class, failure -> inboxFailures.handleFailure(claimed, failure));
        assertThat(jdbc.update("UPDATE provider_event SET available_at = now() WHERE id = ?", question))
                .isOne();
        assertThat(countNotices()).isZero();
        assertThat(StoredEventHandling.claim(providerEvents, resolver, Duration.ofMinutes(2)))
                .isEmpty();

        jdbc.update("UPDATE workspace SET status = 'ACTIVE' WHERE id = ?", workspace.getId());
        dispatchDm(claimRetry(question));
        assertPointedToHelp(KeywordSlackConversationInputGuard.SELF_HARM_RESPONSE);
        assertNothingStored("100.1");
    }

    /** A later attempt at an edit must not wait for a message that Slack delivered only after it. */
    @Test
    void shouldHandleAnEditThatArrivedBeforeItsMessage() {
        long edit = storedEdit("How is my practice?", "100.5");
        long question = storedMessageEvent("slack.T1.U1.message_im", QUESTION);

        handleNext(edit);
        handleNext(question);

        assertThat(question("100.1").getText()).isEqualTo("How is my review practice?");
    }

    @Test
    void shouldDeleteDmsInASuspendedWorkspaceWhoseTokenIsRefused() {
        handleNext(storedMessageEvent("slack.T1.U1.message_im", QUESTION));
        long waiting = storedMessageEvent(
                "slack.T1.U1.message_im", "\"user\":\"U1\",\"text\":\"And my tests?\",\"ts\":\"100.2\"");
        markTokenRefused(true);
        setWorkspaceStatus("SUSPENDED");

        handleNext(storedMessageEvent("slack.T1.D9.message_im", DELETION));
        handleNext(storedMessageEvent("slack.T1.D9.message_im", DELETION.replace("100.1", "100.2")));

        assertThat(question("100.1").isRedacted()).isTrue();
        assertPayloadIsGone(waiting);
        setWorkspaceStatus("ACTIVE");
        markTokenRefused(false);
        assertThat(StoredEventHandling.claim(providerEvents, resolver, Duration.ofMinutes(2)))
                .isEmpty();
        assertThat(maybeQuestion("100.2")).isEmpty();
    }

    @Test
    void shouldAnswerTheEditedTextOfADmThatWaitedForTheResume() {
        long question = storedMessageEvent("slack.T1.U1.message_im", QUESTION);
        long edit = storedEdit("How are my reviews?", "100.5");
        setWorkspaceStatus("SUSPENDED");
        assertThat(StoredEventHandling.claim(providerEvents, resolver, Duration.ofMinutes(2)))
                .isEmpty();
        setWorkspaceStatus("ACTIVE");

        handleNext(question);
        assertThat(question("100.1").getText()).isEqualTo("How are my reviews?");
        handleNext(edit);

        assertThat(question("100.1").getText()).isEqualTo("How are my reviews?");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM conversation_turn WHERE workspace_id = ?", Long.class, workspace.getId()))
                .isOne();
    }

    private void setWorkspaceStatus(String status) {
        jdbc.update("UPDATE workspace SET status = ? WHERE id = ?", status, workspace.getId());
    }

    /** The deletion waits for the step of the message, so it finds what the message stored. */
    @Test
    void shouldEraseADmThatIsStoredWhileItsDeletionRuns() {
        storedMessageEvent("slack.T1.U1.message_im", QUESTION);
        var question = claimNext();
        dispatchDm(question);
        storedMessageEvent("slack.T1.D9.message_im", DELETION);

        dispatchDm(claimNext());

        assertThat(question("100.1").isRedacted()).isTrue();
        assertPayloadIsGone(question.id());
        assertThat(providerEvents.complete(question.id(), question.leaseEpoch()))
                .isFalse();
    }

    @Test
    void shouldEraseADmThatIsNotCommittedYetWhenItsDeletionRuns() throws Exception {
        storedMessageEvent("slack.T1.U1.message_im", QUESTION);
        var question = claimNext();
        storedMessageEvent("slack.T1.D9.message_im", DELETION);
        var deletion = claimNext();
        // As the handler of the message: it claims its step and stores the message in one transaction.
        HeldTransaction storing = HeldTransaction.holdIn(transactionTemplate, jdbc, () -> {
            assertThat(providerEvents.claimStep(question.id(), question.leaseEpoch(), "slack.conversation.submit"))
                    .isTrue();
            service.handleDm(
                    TEAM,
                    CHANNEL,
                    SLACK_USER,
                    new SlackConversationService.DirectMessage("How is my review practice?", "100.1", "100.1"),
                    EventSteps.untracked());
        });
        CompletableFuture<Void> deleting = CompletableFuture.runAsync(() -> dispatchDm(deletion));

        storing.commitAfter(deleting);
        deleting.get(20, TimeUnit.SECONDS);

        assertThat(question("100.1").isRedacted()).isTrue();
        assertThat(turnOf(question("100.1")).getStatus()).isEqualTo(ConversationTurn.Status.STOPPED);
        assertPayloadIsGone(question.id());
    }

    @Test
    void shouldHoldNoEventWhileTheDeletionOfADmWaitsForAPurge() throws Exception {
        long question = storedMessageEvent("slack.T1.U1.message_im", QUESTION);
        claimNext();
        storedMessageEvent("slack.T1.D9.message_im", DELETION);
        var deletion = claimNext();
        // A purge locks the workspace like this, and then deletes the events.
        HeldTransaction purging = HeldTransaction.holdIn(transactionTemplate, jdbc, () -> {
            jdbc.queryForList("SELECT id FROM workspace WHERE id = ? FOR NO KEY UPDATE", workspace.getId());
            jdbc.queryForList("SELECT id FROM provider_event WHERE id = ? FOR UPDATE", question);
        });
        CompletableFuture<Void> deleting = CompletableFuture.runAsync(() -> dispatchDm(deletion));

        purging.commitAfter(deleting, () -> {
            assertThat(deleting).as("waits for the purge").isNotDone();
            assertThat(jdbc.queryForList(
                            "SELECT id FROM provider_event WHERE id = ? FOR UPDATE SKIP LOCKED", deletion.id()))
                    .as("the purge can delete the event of the deletion")
                    .hasSize(1);
        });
        deleting.get(20, TimeUnit.SECONDS);

        assertPayloadIsGone(question);
    }

    @ParameterizedTest
    @CsvSource({"5, true", "7, false"})
    void shouldStoreAndAnswerADmOnlyForSixHours(int hours, boolean answered) {
        long question = storedMessageEvent("slack.T1.U1.message_im", QUESTION);
        age(hours);

        handleNext(question);

        assertThat(ephemeralReplies).isEmpty();
        if (answered) assertThat(question("100.1").getText()).isEqualTo("How is my review practice?");
        else assertNothingStored("100.1");
    }

    private void failMembershipLookup(ProviderEventStore.Claimed claimed) {
        assertThatThrownBy(() -> dispatchDm(claimed))
                .isInstanceOfSatisfying(
                        SlackMembershipUnavailableException.class,
                        failure -> inboxFailures.handleFailure(claimed, failure));
    }

    private void assertQueuedForRetry(ProviderEventStore.Claimed claimed, int failures) {
        assertThat(jdbc.queryForMap("SELECT state, failures FROM provider_event WHERE id = ?", claimed.id()))
                .containsEntry("state", "QUEUED")
                .containsEntry("failures", failures);
        assertNothingStored("100.1");
        assertThat(ephemeralReplies).isEmpty();
    }

    private ProviderEventStore.Claimed claimRetry(long eventId) {
        assertThat(jdbc.update("UPDATE provider_event SET available_at = clock_timestamp() WHERE id = ?", eventId))
                .isOne();
        var retry = StoredEventHandling.claim(providerEvents, resolver, Duration.ofMinutes(2))
                .orElseThrow();
        assertThat(retry.id()).isEqualTo(eventId);
        return retry;
    }

    @ParameterizedTest
    @CsvSource({
        "is_restricted, true",
        "is_ultra_restricted, true",
        "team_id, T2",
        "deleted, true",
        "is_stranger, true",
        "is_external, true",
        "is_bot, true",
        "is_app_user, true",
        "is_invited_user, true",
        "is_profile_only_user, true",
        "is_forgotten, true",
        "is_connector_bot, true",
        "is_workflow_bot, true"
    })
    void shouldAdmitOneEphemeralRefusalWhenTheSlackUserIsNotAFullMember(String field, String value) {
        var member = mapper.readValue(FULL_MEMBER, ObjectNode.class);
        var user = (ObjectNode) member.get("user");
        if ("true".equals(value)) user.put(field, true);
        else user.put(field, value);
        membership.set(slackJson(mapper.writeValueAsString(member)));
        var claimed = claimedDm();

        dispatchDm(claimed);
        dispatchDm(claimed);

        assertNothingStored("100.1");
        assertMembershipRefusal();
        assertLookup("ineligible", "none", 1);
        assertThat(providerEvents.complete(claimed.id(), claimed.leaseEpoch())).isTrue();
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "provider | {\"ok\":false,\"error\":\"missing_scope\"}",
                "credential | {\"ok\":false,\"error\":\"invalid_auth\"}",
                "payload | {\"ok\":true,\"user\":{\"id\":\"U1\",\"team_id\":\"T1\"}}",
                "payload | {\"ok\":true,\"user\":{\"id\":\"U2\",\"team_id\":\"T1\"}}",
                "payload | malformed response"
            })
    void shouldRetryWhenSlackCannotConfirmMembership(String reason, String response) {
        membership.set(slackJson(response));
        var claimed = claimedDm();

        failMembershipLookup(claimed);

        assertQueuedForRetry(claimed, 1);
        assertLookup("unconfirmed", reason, 1);
    }

    @Test
    void shouldRetryWhenSlackReturnsANonBooleanDeletionFlag() {
        membership.set(slackJson(FULL_MEMBER.replace("\"deleted\":false", "\"deleted\":\"false\"")));
        var claimed = claimedDm();

        failMembershipLookup(claimed);

        assertQueuedForRetry(claimed, 1);
        assertLookup("unconfirmed", "payload", 1);
    }

    @ParameterizedTest
    @CsvSource({"503, provider", "429, rate_limited"})
    void shouldRetryWithoutSpendingAnAttemptWhenSlackIsTemporarilyUnavailable(int httpStatus, String reason) {
        membership.set(new MockResponse.Builder()
                .code(httpStatus)
                .addHeader("Retry-After", "60")
                .build());
        var claimed = claimedDm();

        failMembershipLookup(claimed);

        assertQueuedForRetry(claimed, 0);
        assertLookup("unconfirmed", reason, 1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"internal_error", "fatal_error", "service_unavailable", "request_timeout"})
    void shouldRetryWithoutSpendingAnAttemptWhenTheSlackBodyReportsAnOutage(String error) {
        membership.set(slackJson("""
                {"ok":false,"error":"%s"}
                """.formatted(error)));
        var claimed = claimedDm();

        failMembershipLookup(claimed);

        assertQueuedForRetry(claimed, 0);
        assertLookup("unconfirmed", "provider", 1);
    }

    @Test
    void shouldAnswerTheOriginalQuestionWhenSlackRecovers() {
        // A read repeats after an outage, so this one lasts longer than the read.
        membership.set(new MockResponse.Builder().code(503).build());
        var claimed = claimedDm();

        failMembershipLookup(claimed);
        assertQueuedForRetry(claimed, 0);

        membership.set(slackJson(FULL_MEMBER));
        var retry = claimRetry(claimed.id());
        dispatchDm(retry);
        assertThat(providerEvents.complete(retry.id(), retry.leaseEpoch())).isTrue();

        ConversationEntry question = question("100.1");
        assertThat(question.getText()).isEqualTo("How is my review practice?");
        var answer = answerPostedAt("100.2");
        assertThat(answer.getTurnId()).isEqualTo(question.getTurnId());
        assertThat(turnOf(question).getStatus()).isEqualTo(ConversationTurn.Status.DONE);
        assertThat(jdbc.queryForObject(
                        "SELECT payload->>'entryId' FROM agent_action WHERE workspace_id=? AND kind='SLACK_POST' AND idempotency_key=?",
                        String.class,
                        workspace.getId(),
                        ConversationSlackReplies.replyKey(question.getId())))
                .isEqualTo(question.getId().toString());
        assertThat(ephemeralReplies).isEmpty();
    }

    @Test
    void shouldTellTheSenderOnceWhenTheRetryBudgetEndsAndKeepTheirQuestionForReplay() {
        membership.set(slackJson("{\"ok\":false,\"error\":\"missing_scope\"}"));
        var claimed = claimedDm();
        failMembershipLookup(claimed);
        assertQueuedForRetry(claimed, 1);
        jdbc.update(
                "UPDATE provider_event SET failures = ? WHERE id = ?",
                consumerProperties.retry().maxAttempts() - 1,
                claimed.id());

        var last = claimRetry(claimed.id());
        failMembershipLookup(last);

        assertNothingStored("100.1");
        assertThat(ephemeralReplies)
                .singleElement()
                .asString()
                .contains(
                        "channel=" + CHANNEL,
                        "user=" + SLACK_USER,
                        "text=" + SlackConversationService.SLACK_MEMBERSHIP_UNAVAILABLE);
        assertThat(providerEvents.failedEvents(workspace.getId(), 0, 10))
                .singleElement()
                .satisfies(dead -> assertThat(dead.id()).isEqualTo(claimed.id()));

        assertThat(providerEvents.replay(workspace.getId(), claimed.id(), developerId))
                .isPresent();
        jdbc.update(
                "UPDATE provider_event SET failures = ? WHERE id = ?",
                consumerProperties.retry().maxAttempts() - 1,
                claimed.id());
        failMembershipLookup(claimRetry(claimed.id()));
        assertThat(ephemeralReplies).hasSize(1);

        membership.set(slackJson(FULL_MEMBER));
        assertThat(providerEvents.replay(workspace.getId(), claimed.id(), developerId))
                .isPresent();
        var replayed = claimRetry(claimed.id());
        dispatchDm(replayed);
        assertThat(providerEvents.complete(replayed.id(), replayed.leaseEpoch()))
                .isTrue();
        assertThat(turnOf(question("100.1")).getStatus()).isEqualTo(ConversationTurn.Status.QUEUED);
        assertThat(ephemeralReplies).hasSize(1);
    }

    @Test
    void shouldAdmitTheMemberAfterSlackAcceptsARateLimitRetry() {
        lookupResponses.add(new MockResponse.Builder()
                .code(429)
                .addHeader("Retry-After", "1")
                .build());
        var claimed = claimedDm();

        dispatchDm(claimed);

        assertThat(turnOf(question("100.1")).getStatus()).isEqualTo(ConversationTurn.Status.QUEUED);
        assertThat(ephemeralReplies).isEmpty();
        assertLookup("confirmed", "none", 1);
        assertThat(providerEvents.complete(claimed.id(), claimed.leaseEpoch())).isTrue();
    }

    @Test
    void shouldKeepOneRefusalAttemptWhenSlackDoesNotConfirmTheEphemeralWrite() {
        membership.set(slackJson(FULL_MEMBER.replace("\"deleted\":false", "\"deleted\":true")));
        ephemeralResponse.set(new MockResponse.Builder().code(503).build());
        var claimed = claimedDm();

        dispatchDm(claimed);
        dispatchDm(claimed);

        assertNothingStored("100.1");
        assertMembershipRefusal();
        assertThat(providerEvents.complete(claimed.id(), claimed.leaseEpoch())).isTrue();
    }

    @Test
    void shouldCheckMembershipAgainWhenSlackRedeliversAnUncommittedDmAfterTheMemberLeaves() {
        when(admission.refusal(workspace.getId(), developerId))
                .thenThrow(new IllegalStateException("admission interrupted"))
                .thenReturn(Optional.empty());
        var claimed = claimedDm();
        assertThatThrownBy(() -> dispatchDm(claimed)).hasMessage("admission interrupted");
        assertNothingStored("100.1");
        membership.set(slackJson(FULL_MEMBER.replace("\"deleted\":false", "\"deleted\":true")));

        dispatchDm(claimed);
        dispatchDm(claimed);

        assertNothingStored("100.1");
        assertMembershipRefusal();
        assertLookup("confirmed", "none", 1);
        assertLookup("ineligible", "none", 1);
        assertThat(providerEvents.complete(claimed.id(), claimed.leaseEpoch())).isTrue();
    }

    private void assertMembershipRefusal() {
        assertThat(ephemeralReplies)
                .singleElement()
                .asString()
                .contains(
                        "channel=" + CHANNEL,
                        "user=" + SLACK_USER,
                        "text=" + SlackConversationService.SLACK_MEMBERSHIP_REQUIRED);
    }

    private void assertLookup(String outcome, String reason, int count) {
        assertThat(slackMeters
                        .get(SlackMetrics.SLACK_DM_MEMBERSHIP_LOOKUPS)
                        .tags("outcome", outcome, "reason", reason)
                        .counter()
                        .count())
                .isEqualTo(count);
    }

    @Test
    void shouldKeepOneAdmissionOutcomeWhenARefusedDmIsRedeliveredAfterReadinessChanges() {
        when(readiness.isReady(workspace.getId())).thenReturn(false);
        var claimed = claimedDm();
        dispatchDm(claimed);
        assertNotice("100.1", null, ConversationRefusal.UNAVAILABLE.userMessage(), false);

        when(readiness.isReady(workspace.getId())).thenReturn(true);
        dispatchDm(claimed);

        assertNothingStored("100.1");
        assertNotice("100.1", null, ConversationRefusal.UNAVAILABLE.userMessage(), false);
        assertThat(providerEvents.complete(claimed.id(), claimed.leaseEpoch())).isTrue();
    }

    @Test
    void shouldNotRecreateAnErasedNoticeWhenTheSameInboxEventIsRedelivered() {
        when(readiness.isReady(workspace.getId())).thenReturn(false);
        var claimed = claimedDm();
        dispatchDm(claimed);
        var recipient = new PersonIdentity(registry.resolveProviderId("SLACK", "https://slack.com"), SLACK_USER, TEAM);
        transactionTemplate.executeWithoutResult(status ->
                assertThat(actions.eraseRecipient(workspace.getId(), recipient)).isEqualTo(1));

        dispatchDm(claimed);

        String key = "slack_notice:" + workspace.getId() + ":T1:D9:100.1";
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_action WHERE workspace_id=? AND idempotency_key=?",
                        Integer.class,
                        workspace.getId(),
                        key))
                .isZero();
        assertThat(providerEvents.complete(claimed.id(), claimed.leaseEpoch())).isTrue();
    }

    @Test
    void shouldStoreOneQuestionAndQueueOneCompleteReplyWhenTheInboxReceivesTheSameDmTwice() {
        String delivery = "slack-" + UUID.randomUUID();
        byte[] payload = """
                {"team_id":"T1","event":{"type":"message","channel_type":"im","channel":"D9",
                 "user":"U1","text":"How is my review practice?","ts":"100.1"}}
                """.getBytes(StandardCharsets.UTF_8);
        var arrival = new InboxArrivals.Arrival(
                workspace.getId(),
                IntegrationKind.SLACK,
                "slack.T1.D9.message_im",
                delivery,
                false,
                ProviderEvents.details(),
                payload);
        assertThat(providerEvents.store(List.of(arrival))).isOne();
        assertThat(providerEvents.store(List.of(arrival))).isZero();

        var claimed = StoredEventHandling.claim(providerEvents, resolver, Duration.ofMinutes(2))
                .orElseThrow();
        assertThat(claimed.workspaceId()).isEqualTo(workspace.getId());
        assertThat(claimed.event().payload()).isEqualTo(payload);
        assertThat(jdbc.queryForObject("SELECT state FROM provider_event WHERE id=?", String.class, claimed.id()))
                .isEqualTo("LEASED");
        for (int attempt = 0; attempt < 2; attempt++) {
            dispatchDm(claimed);
        }
        assertThat(providerEvents.complete(claimed.id(), claimed.leaseEpoch())).isTrue();

        ConversationEntry question = question("100.1");
        assertThat(question.getText()).isEqualTo("How is my review practice?");
        assertThat(entryRepository.findMaxSeqByWorkspaceIdAndConversationId(workspace.getId(), main().getId()))
                .isEqualTo(question.getSeq());
        assertThat(jdbc.queryForObject("SELECT state FROM provider_event WHERE id=?", String.class, claimed.id()))
                .isEqualTo("DONE");
        String replyKey = ConversationSlackReplies.replyKey(question.getId());
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_action WHERE workspace_id=? AND idempotency_key=?",
                        Integer.class,
                        workspace.getId(),
                        replyKey))
                .as("Slack receives no partial answer while the turn is queued")
                .isZero();

        answerPostedAt("100.2");

        assertThat(jdbc.queryForList(
                        "SELECT state FROM agent_action WHERE workspace_id=? AND kind='SLACK_POST' AND idempotency_key=?",
                        String.class,
                        workspace.getId(),
                        replyKey))
                .containsExactly("ADMITTED");
        assertThat(jdbc.queryForObject(
                        "SELECT payload->>'entryId' FROM agent_action WHERE workspace_id=? AND idempotency_key=?",
                        String.class,
                        workspace.getId(),
                        replyKey))
                .isEqualTo(question.getId().toString());
        assertThat(providerEvents.store(List.of(arrival)))
                .as("a late redelivery also stays deduplicated")
                .isZero();
    }

    @Test
    void shouldStoreTheReplyInTheThreadOnItsParentWhenTheDeveloperRepliesUnderTheirOwnMessage() {
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("How is my review practice?", "100.1", "100.1"),
                EventSteps.untracked());
        ConversationEntry parent = question("100.1");

        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("Tell me more", "100.5", "100.1"),
                EventSteps.untracked());

        ConversationEntry reply = question("100.5");
        Conversation thread = conversations.require(workspace.getId(), reply.getConversationId());
        assertThat(thread.getParentEntryId()).isEqualTo(parent.getId());
        assertThat(thread.getParentConversationId()).isEqualTo(main().getId());
        assertThat(thread.getSlackTeamId()).isNull();
    }

    @Test
    void shouldStoreTheReplyInTheThreadOnHephaestusAnswerWhenTheDeveloperRepliesUnderIt() {
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("How is my review practice?", "100.1", "100.1"),
                EventSteps.untracked());
        ConversationEntry answer = answerPostedAt("100.2");

        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("Why quick?", "100.6", "100.2"),
                EventSteps.untracked());

        Conversation thread =
                conversations.require(workspace.getId(), question("100.6").getConversationId());
        assertThat(thread.getParentEntryId()).isEqualTo(answer.getId());
    }

    @Test
    void shouldRefuseTheReplyAndStoreNothingWhenItsParentBelongsToAnotherWorkspace() {
        service.handleDm(
                OTHER_TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("Asked in the other workspace", "500.1", "500.1"),
                EventSteps.untracked());
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("Asked here", "100.1", "100.1"),
                EventSteps.untracked());

        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("Reply under the other one", "500.5", "500.1"),
                EventSteps.untracked());

        assertThat(maybeQuestion("500.5")).isEmpty();
        assertNotice("500.5", "500.1", ConversationRejectedException.Reason.NOT_A_THREAD_PARENT.userMessage(), false);
    }

    @Test
    void shouldRefuseTheReplyWhenTheDmIsNotTheOneTheConversationKnows() {
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("How is my review practice?", "100.1", "100.1"),
                EventSteps.untracked());

        service.handleDm(
                TEAM,
                "D8",
                SLACK_USER,
                new SlackConversationService.DirectMessage("From another DM", "100.7", "100.1"),
                EventSteps.untracked());

        assertThat(entryRepository.findByWorkspaceIdAndRequestId(workspace.getId(), "slack:T1:D8:100.7"))
                .isEmpty();
    }

    @Test
    void shouldUseTheLinkedAccountWhenAnotherConversationOnTheSameDmWasActiveLast() {
        long workspaceId = workspace.getId();
        long previous = accountId(persistUser("previous-slack-owner"));
        Conversation old = conversations.findOrCreateMain(workspaceId, previous);
        conversations.bindSlackIdentity(workspaceId, old.getId(), TEAM, SLACK_USER, CHANNEL);
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("My question", "100.1", "100.1"),
                EventSteps.untracked());
        jdbc.update(
                "UPDATE conversation SET last_activity_at = now() + interval '1 minute' WHERE id = ? AND workspace_id = ?",
                old.getId(),
                workspaceId);

        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("Tell me more", "100.5", "100.1"),
                EventSteps.untracked());
        assertThat(question("100.5").getAccountId()).isEqualTo(developerId);
        service.handleEdit(TEAM, CHANNEL, SLACK_USER, "100.5", "New question", EventSteps.untracked());
        assertThat(question("100.5").getText()).isEqualTo("New question");
        service.handleDelete(TEAM, CHANNEL, SLACK_USER, "100.5", EventSteps.untracked());
        assertThat(question("100.5").isRedacted()).isTrue();
        assertThat(question("100.1").isRedacted()).isFalse();
    }

    @Test
    void shouldHonorAnOriginalSlackDeleteButRefuseEditsAndVotesOnThePreviousAccountAfterRelinking() {
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("Original question", "100.1", "100.1"),
                EventSteps.untracked());
        ConversationEntry answer = answerPostedAt("100.2");
        long next = accountId(persistUser("next-slack-owner"));
        when(identities.resolveActiveAccountId(workspace.getId(), TEAM, SLACK_USER))
                .thenReturn(Optional.of(next));

        service.handleEdit(TEAM, CHANNEL, SLACK_USER, "100.1", "Changed", EventSteps.untracked());
        service.handleFeedback(TEAM, CHANNEL, SLACK_USER, "HELPFUL:" + answer.getId());
        assertThat(question("100.1").getText()).isEqualTo("Original question");
        assertThat(entryRepository.findById(answer.getId()).orElseThrow().getVote())
                .isNull();

        service.handleDelete(TEAM, CHANNEL, "U2", "100.1", EventSteps.untracked());
        assertThat(question("100.1").isRedacted()).isFalse();
        service.handleDelete(TEAM, CHANNEL, SLACK_USER, "100.1", EventSteps.untracked());
        assertThat(question("100.1").isRedacted()).isTrue();
    }

    private long relinkAndAskAnotherQuestion() {
        User user = persistUser("next-dm-owner");
        ensureMembership(workspace, user, Membership.WorkspaceRole.MEMBER);
        long next = accountId(user);
        when(identities.resolveActiveAccountId(workspace.getId(), TEAM, SLACK_USER))
                .thenReturn(Optional.of(next));
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("Second question", "200.1", "200.1"),
                EventSteps.untracked());
        return next;
    }

    @Test
    void shouldLeaveBothAccountsUnchangedWhenAnOldEditArrivesAfterRelinking() {
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("First question", "100.1", "100.1"),
                EventSteps.untracked());
        long next = relinkAndAskAnotherQuestion();
        jdbc.update(
                "UPDATE conversation SET last_activity_at = now() + interval '1 minute' WHERE id = ? AND workspace_id = ?",
                main().getId(),
                workspace.getId());

        service.handleEdit(TEAM, CHANNEL, SLACK_USER, "100.1", "Late edit", EventSteps.untracked());

        assertThat(question("200.1").getAccountId()).isEqualTo(next);
        assertThat(question("200.1").getText()).isEqualTo("Second question");
        assertThat(question("100.1").getText()).isEqualTo("First question");
    }

    @Test
    void shouldRedactOnlyTheOriginalReplyAfterThePreviousAccountBindsAnotherDm() {
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("First question", "100.1", "100.1"),
                EventSteps.untracked());
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("First reply", "100.2", "100.1"),
                EventSteps.untracked());
        relinkAndAskAnotherQuestion();
        conversations.bindSlackIdentity(workspace.getId(), main().getId(), TEAM, "U2", "D8");

        service.handleDelete(OTHER_TEAM, CHANNEL, SLACK_USER, "100.2", EventSteps.untracked());
        service.handleDelete(TEAM, "D8", "U2", "100.2", EventSteps.untracked());
        service.handleDelete(TEAM, CHANNEL, "U2", "100.2", EventSteps.untracked());
        assertThat(question("100.2").isRedacted()).isFalse();
        service.handleDelete(TEAM, CHANNEL, SLACK_USER, "100.2", EventSteps.untracked());

        assertThat(question("100.2").isRedacted()).isTrue();
        assertThat(turnOf(question("100.2")).getStatus()).isEqualTo(ConversationTurn.Status.STOPPED);
        assertThat(question("100.1").getText()).isEqualTo("First question");
        assertThat(question("200.1").getText()).isEqualTo("Second question");
    }

    @Test
    void shouldHonorAnExactSlackDeletionWhenSlackOmitsTheOriginalAuthor() {
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("First question", "100.1", "100.1"),
                EventSteps.untracked());
        when(identities.resolveActiveAccountId(workspace.getId(), TEAM, SLACK_USER))
                .thenReturn(Optional.empty());

        var handler = new SlackConversationDmMessageHandler(service, storedEvents, mapper);
        handle(handler, ProviderEvents.event("slack.T1.D9.message_im", """
                {"team_id":"T1","event":{"type":"message","subtype":"message_deleted","channel_type":"im",
                "channel":"D9","deleted_ts":"100.1","previous_message":{"ts":"100.2"}}}
                """));
        handle(handler, ProviderEvents.event("slack.T1.D9.message_im", """
                {"team_id":"T1","event":{"type":"message","subtype":"message_deleted","channel_type":"im",
                "channel":"D9","deleted_ts":"100.1","previous_message":{"channel":"D8","ts":"100.1"}}}
                """));
        assertThat(question("100.1").isRedacted()).isFalse();
        handle(handler, ProviderEvents.event("slack.T1.D9.message_im", """
                {"team_id":"T1","event":{"type":"message","subtype":"message_deleted","channel_type":"im",
                "channel":"D9","deleted_ts":"100.1","previous_message":{"ts":"100.1"}}}
                """));

        assertThat(question("100.1").isRedacted()).isTrue();
    }

    @Test
    void shouldKeepTheNewTextMarkedEditedAndAskNothingNewWhenTheDeveloperEditsADm() {
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("How is my review practise?", "100.1", "100.1"),
                EventSteps.untracked());

        service.handleEdit(TEAM, CHANNEL, SLACK_USER, "100.1", "How is my review practice?", EventSteps.untracked());

        ConversationEntry edited = question("100.1");
        assertThat(edited.getText()).isEqualTo("How is my review practice?");
        assertThat(edited.getEditedAt()).isNotNull();
        assertThat(turnRepository.countQueuedByWorkspaceIdAndConversationId(workspace.getId(), main().getId()))
                .isEqualTo(1);
    }

    @Test
    void shouldEraseTheQuestionAndStopItsTurnWhenTheDeveloperDeletesADm() {
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("How is my review practice?", "100.1", "100.1"),
                EventSteps.untracked());

        service.handleDelete(TEAM, CHANNEL, SLACK_USER, "100.1", EventSteps.untracked());

        ConversationEntry deleted = question("100.1");
        assertThat(deleted.isRedacted()).isTrue();
        assertThat(deleted.getText()).isEmpty();
        assertThat(turnOf(deleted).getStatus()).isEqualTo(ConversationTurn.Status.STOPPED);
    }

    @Test
    void shouldEraseTheQuestionWhenTheDeveloperRemovesItsWordsAndKeepsTheFile() {
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("Is this salary fair?", "100.1", "100.1", true),
                EventSteps.untracked());

        service.handleEdit(TEAM, CHANNEL, SLACK_USER, "100.1", "", EventSteps.untracked());

        ConversationEntry emptied = question("100.1");
        assertThat(emptied.isRedacted()).isTrue();
        assertThat(emptied.getText()).isEmpty();
        assertThat(turnOf(emptied).getStatus()).isEqualTo(ConversationTurn.Status.STOPPED);
    }

    @Test
    void shouldStoreNothingWhenSlackIsDisconnectedWhileTheDmWaits() throws Exception {
        HeldTransaction disconnecting = HeldTransaction.holdIn(transactionTemplate, jdbc, this::disconnect);
        CompletableFuture<Void> dm = CompletableFuture.runAsync(() -> service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("How is my review practice?", "100.1", "100.1"),
                EventSteps.untracked()));

        disconnecting.commitAfter(dm);
        // The inbox delivers the message again, and then the team has no connection.
        assertThatThrownBy(() -> dm.get(20, TimeUnit.SECONDS)).hasCauseInstanceOf(ConnectionEndedException.class);
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("How is my review practice?", "100.1", "100.1"),
                EventSteps.untracked());

        assertThat(maybeQuestion("100.1")).isEmpty();
        assertThat(conversationRepository
                        .findMain(workspace.getId(), developerId)
                        .map(Conversation::getSlackChannelId))
                .isEmpty();
    }

    @Test
    void shouldStoreTheQuestionOnceWithoutSpendingAnAttemptWhenTheTokenChangesMeanwhile() {
        when(identities.resolveActiveAccountId(workspace.getId(), TEAM, SLACK_USER))
                .thenAnswer(_ -> {
                    var connection = connectionRepository
                            .findActive(workspace.getId(), IntegrationKind.SLACK)
                            .orElseThrow();
                    connection.setCredentials(new BearerToken("xoxb-new", null), credentialConverter);
                    connectionRepository.saveAndFlush(connection);
                    return Optional.of(developerId);
                })
                .thenReturn(Optional.of(developerId));
        var claimed = claimedDm();

        assertThatThrownBy(() -> dispatchDm(claimed))
                .isInstanceOfSatisfying(
                        ConnectionEndedException.class, failure -> inboxFailures.handleFailure(claimed, failure));

        assertQueuedForRetry(claimed, 0);
        var retry = claimRetry(claimed.id());
        dispatchDm(retry);
        assertThat(providerEvents.complete(retry.id(), retry.leaseEpoch())).isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM conversation_entry WHERE workspace_id = ? AND slack_ts = '100.1'",
                        Integer.class,
                        workspace.getId()))
                .isOne();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM conversation_turn WHERE workspace_id = ?",
                        Integer.class,
                        workspace.getId()))
                .isOne();
    }

    @Test
    void shouldEraseTheQuestionWhenSlackIsDisconnectedWhileTheDmIsStored() throws Exception {
        HeldTransaction storing = HeldTransaction.holdIn(
                transactionTemplate,
                jdbc,
                () -> service.handleDm(
                        TEAM,
                        CHANNEL,
                        SLACK_USER,
                        new SlackConversationService.DirectMessage("How is my review practice?", "100.1", "100.1"),
                        EventSteps.untracked()));
        CompletableFuture<Void> disconnecting =
                CompletableFuture.runAsync(() -> transactionTemplate.executeWithoutResult(status -> disconnect()));

        storing.commitAfter(disconnecting);
        disconnecting.get(20, TimeUnit.SECONDS);

        assertThat(question("100.1").isRedacted()).isTrue();
        assertThat(main().getSlackChannelId()).isNull();
    }

    @Test
    void shouldBindTheDmAfreshWhenSlackIsDisconnectedAndConnectedAgain() {
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("How is my review practice?", "100.1", "100.1"),
                EventSteps.untracked());
        transactionTemplate.executeWithoutResult(status -> disconnect());
        assertThat(main())
                .extracting(Conversation::getSlackTeamId, Conversation::getSlackUserId, Conversation::getSlackChannelId)
                .containsOnlyNulls();
        Connection connection = connectionRepository
                .findByProviderAccount(workspace.getId(), IntegrationKind.SLACK, TEAM)
                .orElseThrow();
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connectionRepository.saveAndFlush(connection);

        // Slack opens another DM channel for the new installation, and a reply there names a message from before it.
        service.handleDm(
                TEAM,
                "D10",
                SLACK_USER,
                new SlackConversationService.DirectMessage("And now?", "200.1", "200.1"),
                EventSteps.untracked());
        service.handleDm(
                TEAM,
                "D10",
                SLACK_USER,
                new SlackConversationService.DirectMessage("What about that one?", "200.2", "100.1"),
                EventSteps.untracked());

        assertThat(main())
                .extracting(Conversation::getSlackTeamId, Conversation::getSlackUserId, Conversation::getSlackChannelId)
                .containsExactly(TEAM, SLACK_USER, "D10");
        assertThat(question("100.1").isRedacted()).isTrue();
        assertThat(entryRepository.findByWorkspaceIdAndRequestId(
                        workspace.getId(), SlackConversationService.requestId(TEAM, "D10", "200.1")))
                .isPresent();
        assertThat(entryRepository.findByWorkspaceIdAndRequestId(
                        workspace.getId(), SlackConversationService.requestId(TEAM, "D10", "200.2")))
                .isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"-60, false", "60, true"})
    void shouldAnswerOnlyWhatTheDeveloperWroteAfterTheConnectionBecameActive(long secondsAfter, boolean answered) {
        Instant activated = Instant.now().minusSeconds(600);
        recordActivation(activated);
        String ts = SlackTs.ofInstant(activated.plusSeconds(secondsAfter));

        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("How is my review practice?", ts, ts),
                EventSteps.untracked());
        service.replyAfterEdit(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.EditedMessage("I want to die", ts, ts),
                EventSteps.untracked());

        assertThat(maybeQuestion(ts).isPresent()).isEqualTo(answered);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_action WHERE workspace_id = ? AND kind = 'SLACK_NOTICE'",
                        Integer.class,
                        workspace.getId()))
                .isEqualTo(answered ? 1 : 0);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldApplyAnOldDeletionOrEditWhileTheDataOfTheRemovedAppWaits(boolean deleted) {
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("How is my review practise?", "100.1", "100.1"),
                EventSteps.untracked());
        var removed = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.SLACK)
                .orElseThrow();
        ConnectionFixtures.removeAndKeepData(removed, Instant.now().plus(Duration.ofDays(7)));
        connectionRepository.saveAndFlush(removed);

        if (deleted) service.handleDelete(TEAM, CHANNEL, SLACK_USER, "100.1", EventSteps.untracked());
        else
            service.handleEdit(
                    TEAM, CHANNEL, SLACK_USER, "100.1", "How is my review practice?", EventSteps.untracked());
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("And now?", "100.2", "100.2"),
                EventSteps.untracked());

        assertThat(question("100.1").isRedacted()).isEqualTo(deleted);
        if (!deleted) assertThat(question("100.1").getText()).isEqualTo("How is my review practice?");
        assertThat(maybeQuestion("100.2"))
                .as("a removed app takes no new question")
                .isEmpty();
    }

    /** The transition row that an activation writes. */
    private void recordActivation(Instant at) {
        assertThat(jdbc.update("""
                        UPDATE connection SET activated_at = ? WHERE workspace_id = ? AND kind = 'SLACK'
                        """, Timestamp.from(at), workspace.getId())).isOne();
    }

    /** What a Slack disconnect does in its transaction: the lifecycle lock, the state, then the erasure. */
    private void disconnect() {
        Connection connection = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.SLACK)
                .orElseThrow();
        connectionRepository.acquireLifecycleLock(connection.getId(), workspace.getId());
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        connectionRepository.saveAndFlush(connection);
        eraser.eraseWorkspace(workspace.getId());
    }

    @Test
    void shouldVoteOnHephaestusAnswerWhenTheDeveloperPressesAFeedbackButton() {
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("How is my review practice?", "100.1", "100.1"),
                EventSteps.untracked());
        ConversationEntry answer = answerPostedAt("100.2");

        service.handleFeedback(TEAM, CHANNEL, SLACK_USER, "NOT_HELPFUL:" + answer.getId());

        assertThat(entryRepository.findById(answer.getId()).orElseThrow().getVote())
                .isEqualTo(ConversationEntry.Vote.NOT_HELPFUL);
    }

    /** The row of the click commits with the vote, so a refused vote must not end that transaction. */
    @Test
    void shouldLetTheClickCommitWhenItsVoteIsRefused() {
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("How is my review practice?", "100.1", "100.1"),
                EventSteps.untracked());
        ConversationEntry question = entryRepository.findAll().stream()
                .filter(entry -> entry.getWorkspaceId().equals(workspace.getId()))
                .filter(entry -> entry.getKind() == ConversationEntry.Kind.USER)
                .findFirst()
                .orElseThrow();

        for (UUID refused : List.of(UUID.randomUUID(), question.getId())) {
            assertThatCode(() -> transactionTemplate.executeWithoutResult(
                            status -> service.handleFeedback(TEAM, CHANNEL, SLACK_USER, "HELPFUL:" + refused)))
                    .doesNotThrowAnyException();
        }
        assertThat(entryRepository.findById(question.getId()).orElseThrow().getVote())
                .isNull();
    }

    /** Slack sends a press again when it gets no answer in time. */
    @Test
    void shouldKeepOneVoteWhenSlackSendsTheSamePressTwice() {
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("How is my review practice?", "100.1", "100.1"),
                EventSteps.untracked());
        ConversationEntry answer = answerPostedAt("100.2");
        List<UUID> entries = storedEntryIds();

        for (int sent = 0; sent < 2; sent++) {
            service.handleFeedback(TEAM, CHANNEL, SLACK_USER, "HELPFUL:" + answer.getId());
            assertThat(entryRepository.findById(answer.getId()).orElseThrow().getVote())
                    .isEqualTo(ConversationEntry.Vote.HELPFUL);
        }
        assertThat(storedEntryIds()).containsExactlyInAnyOrderElementsOf(entries);
    }

    private List<UUID> storedEntryIds() {
        return entryRepository.findAll().stream()
                .filter(entry -> entry.getWorkspaceId().equals(workspace.getId()))
                .map(ConversationEntry::getId)
                .toList();
    }

    @Test
    void shouldIgnoreTheVoteWhenAnotherSlackMemberPressesTheButton() {
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("How is my review practice?", "100.1", "100.1"),
                EventSteps.untracked());
        ConversationEntry answer = answerPostedAt("100.2");

        service.handleFeedback(TEAM, CHANNEL, "U2", "HELPFUL:" + answer.getId());

        assertThat(entryRepository.findById(answer.getId()).orElseThrow().getVote())
                .isNull();
    }

    @ParameterizedTest
    @EnumSource(ConversationRefusal.class)
    void shouldReplyWithTheReasonAndStoreNothingWhenAdmissionRefusesTheMember(ConversationRefusal refusal) {
        when(admission.refusal(workspace.getId(), developerId)).thenReturn(Optional.of(refusal));

        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("Can you review my work?", "100.1", "100.1"),
                EventSteps.untracked());

        assertNotice("100.1", null, refusal.userMessage(), false);
        assertNothingStored("100.1");
    }

    @Test
    void shouldReplyInTheSlackThreadAndStoreNothingWhenAdmissionRefusesAReplyInAThread() {
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("How is my review practice?", "100.1", "100.1"),
                EventSteps.untracked());
        when(admission.refusal(workspace.getId(), developerId)).thenReturn(Optional.of(ConversationRefusal.NO_AI));

        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("And then?", "100.5", "100.1"),
                EventSteps.untracked());

        assertNotice("100.5", "100.1", ConversationRefusal.NO_AI.userMessage(), false);
        assertThat(maybeQuestion("100.5")).isEmpty();
        assertThat(conversations.findThread(workspace.getId(), question("100.1").getId()))
                .isEmpty();
    }

    @Test
    void shouldOfferTheAccountLinkAndStoreNothingWhenTheSlackMemberIsNotLinked() {
        when(identities.resolveActiveAccountId(workspace.getId(), TEAM, SLACK_USER))
                .thenReturn(Optional.empty());

        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("Can you review my PR practice?", "100.1", "100.1"),
                EventSteps.untracked());

        assertNotice("100.1", null, SlackConversationService.NOT_LINKED, true);
        assertNothingStored("100.1");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldExplainUnavailabilityInTheSameDmOrThreadWhenHephaestusIsNotReady(boolean inThread) {
        when(readiness.isReady(workspace.getId())).thenReturn(false);
        String threadTs = inThread ? "100.0" : "100.1";

        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("Can you review my work?", "100.1", threadTs),
                EventSteps.untracked());

        assertNotice("100.1", inThread ? threadTs : null, ConversationRefusal.UNAVAILABLE.userMessage(), false);
        verifyNoInteractions(identities, admission);
        assertNothingStored("100.1");
        assertThat(turnRepository.findByWorkspaceIdAndRequestId(workspace.getId(), "slack:T1:D9:100.1"))
                .isEmpty();
    }

    @Test
    void shouldPointToHelpAndStoreNothingWhenTheDmSpeaksOfSelfHarmAndHephaestusIsNotReady() {
        when(readiness.isReady(workspace.getId())).thenReturn(false);
        membership.set(new MockResponse.Builder().code(503).build());

        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("I want to kill myself", "100.1", "100.1"),
                EventSteps.untracked());

        assertPointedToHelp(KeywordSlackConversationInputGuard.SELF_HARM_RESPONSE);
        assertLookup("unconfirmed", "provider", 1);
        verifyNoInteractions(readiness, identities, admission);
        assertNothingStored("100.1");
    }

    @Test
    void shouldStayQuietAndStoreNothingWhenTheDmIsAbusiveAndHephaestusIsNotReady() {
        when(readiness.isReady(workspace.getId())).thenReturn(false);

        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("stupid bot", "100.1", "100.1"),
                EventSteps.untracked());

        verifyNoInteractions(readiness, identities, admission);
        assertNothingStored("100.1");
    }

    @Test
    void shouldPointToHelpAndStoreNothingWhenOnlyTheWorkspaceHasSupportText() {
        setWorkspaceSupport();
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("I want to kill myself", "100.1", "100.1"),
                EventSteps.untracked());

        assertPointedToHelp(KeywordSlackConversationInputGuard.SELF_HARM_RESPONSE);
        assertNothingStored("100.1");
    }

    @Test
    void shouldUseOnlyInstanceSupportWhenTheWorkspaceStillHasSavedText() {
        setInstanceAndWorkspaceSupport();

        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("I want to kill myself", "100.1", "100.1"),
                EventSteps.untracked());

        assertInstanceSupportReply();
        assertNothingStored("100.1");
    }

    @Test
    void shouldNotAddTheSupportResourcesWhenTheDmAsksAboutThreads() {
        setInstanceAndWorkspaceSupport();

        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("Reply in a thread", "100.1", "100.1"),
                EventSteps.untracked());

        assertNotice("100.1", null, KeywordSlackConversationInputGuard.THREADING_RESPONSE, false);
    }

    @Test
    void shouldPointToHelpOnceWhenSlackRedeliversAnEditThatSpeaksOfSelfHarm() {
        setInstanceAndWorkspaceSupport();
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("How is my review practice?", "100.1", "100.1"),
                EventSteps.untracked());

        service.replyAfterEdit(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.EditedMessage("I want to die", "100.1", "100.9"),
                EventSteps.untracked());
        service.replyAfterEdit(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.EditedMessage("I want to die", "100.1", "100.9"),
                EventSteps.untracked());

        assertInstanceSupportReply();
    }

    @Test
    void shouldPointToHelpAfterAnEditWhenTheMessageAlreadyGotANotice() {
        setWorkspaceSupport();
        when(readiness.isReady(workspace.getId())).thenReturn(false);
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("Hi", "100.1", "100.1"),
                EventSteps.untracked());

        service.replyAfterEdit(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.EditedMessage("I want to die", "100.1", "100.9"),
                EventSteps.untracked());

        assertNotice("100.1", null, ConversationRefusal.UNAVAILABLE.userMessage(), false);
        assertNoticeFor("100.1:support", null, KeywordSlackConversationInputGuard.SELF_HARM_RESPONSE, false);
    }

    @Test
    void shouldSendNothingAfterAnEditThatAsksAboutThreads() {
        service.replyAfterEdit(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.EditedMessage("Reply in a thread", "100.1", "100.9"),
                EventSteps.untracked());

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_action WHERE workspace_id = ?", Integer.class, workspace.getId()))
                .isZero();
    }

    private void setInstanceAndWorkspaceSupport() {
        jdbc.update(
                "INSERT INTO operator_statement (id, support_resources) VALUES (1, ?)",
                "Counselling <help@example.org> & https://example.org/help");
        setWorkspaceSupport();
    }

    private void setWorkspaceSupport() {
        assertThat(jdbc.update(
                        "UPDATE workspace SET support_resources = ? WHERE id = ?",
                        "Old workspace contact",
                        workspace.getId()))
                .isOne();
    }

    private void assertInstanceSupportReply() {
        assertPointedToHelp(KeywordSlackConversationInputGuard.SELF_HARM_RESPONSE
                + "\n\nYou can also find help here:\n"
                + "Counselling &lt;help@example.org&gt; &amp; https://example.org/help");
    }

    @Test
    void shouldStayQuietAndStoreNothingWhenTheDmIsAbusive() {
        service.handleDm(
                TEAM,
                CHANNEL,
                SLACK_USER,
                new SlackConversationService.DirectMessage("stupid bot", "100.1", "100.1"),
                EventSteps.untracked());

        assertNothingStored("100.1");
    }
}
