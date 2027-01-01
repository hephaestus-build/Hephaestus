package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events;

import static de.tum.cit.aet.hephaestus.testconfig.SlackPostTestSupport.admittedPost;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredDisconnects;
import de.tum.cit.aet.hephaestus.actions.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.actions.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.ai.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.ai.runtime.SessionCallbacks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventConsumer;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.connection.SlackConnectionStrategy;
import de.tum.cit.aet.hephaestus.mentoring.conversation.turn.ConversationAdmission;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackConversation;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.mentoring.runtime.SessionReplies;
import de.tum.cit.aet.hephaestus.mentoring.spi.ConversationReadinessQuery;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.testconfig.ApiWebTestClient;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SilentModeRows;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.ResourceAccessException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * A person writes to Hephaestus in a Slack direct message and Hephaestus answers there: from the signed event to the
 * answer that Slack holds. Slack and the runtime are stubs, and {@link Session} stands in for the personal session.
 */
class SlackConversationIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String TEAM = "TDIRECT";
    private static final String USER = "UASKS";
    private static final String STRANGER = "USTRANGER";
    private static final String DM = "DDIRECT";
    private static final String QUESTION = "question-words-of-a-person: how do I split this change?";
    private static final String EDITED = "edited-words-of-a-person: how do I split this review?";
    private static final String ANSWER = "answer-words-to-a-person: start with the rename.";

    /** What is private in this test, in the text of the person and in the answer to them. */
    private static final List<String> WORDS =
            List.of("question-words-of-a-person", "edited-words-of-a-person", "answer-words-to-a-person");

    private enum Stage {
        NOT_ANSWERED,
        ANSWER_WAITS,
        ANSWER_SENT
    }

    @Autowired
    private RuntimeClient runtime;

    // Which model answers a person has its own tests.
    @MockitoBean
    private ConversationAdmission admission;

    @MockitoBean
    private ConversationReadinessQuery readiness;

    @Autowired
    private SlackMessageService slack;

    @Autowired
    private SlackConversation personal;

    @Autowired
    private SlackConversationService conversations;

    @Autowired
    private ProviderEventConsumer events;

    @Autowired
    private ActionExecutor outbox;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionProblemRecorder problems;

    @Autowired
    private ReplaceToken tokens;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private ConnectionLifecycle lifecycle;

    @Autowired
    private ConnectionErasures erasures;

    @Autowired
    private SlackConnectionStrategy strategy;

    @Autowired
    private RestoredDisconnects restored;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private WebTestClient http;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private SystemSecrets signingKeys;

    private static final String signingSecret = "test-signing-key";
    private WorkFixtures.SlackApp app;

    private final Session session = new Session();
    private final List<SlackMessageService.Outgoing> posts = new ArrayList<>();
    private final ListAppender<ILoggingEvent> logged = new ListAppender<>();
    private Receiver receiver;
    private long workspace;
    private long owner;
    private long account;
    private int messages;

    /** The number of each answer in the session, by the message that it answers. */
    private final Map<String, Integer> numbers = new LinkedHashMap<>();

    @BeforeEach
    void connect() {
        SilentModeRows.turnOff(fixtureSql);
        var admin = persistUser("testuser");
        var space = createWorkspace("direct", "Direct", "direct", AccountType.ORG, admin);
        var person = persistUser("personal");
        ensureMembership(space, person, Membership.WorkspaceRole.MEMBER);
        workspace = space.getId();
        owner = accountId(admin);
        account = accountId(person);
        var connection = ConnectionFixtures.slack(workspace, new SlackConfig(TEAM, "UBOT", null, "Slack", null));
        app = WorkFixtures.slackApp(workspace);
        app.signWith(signingKeys, signingSecret);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        receiver = new Receiver(workspace, connection.getId());
        ConnectionFixtures.storeToken(tokens, connections, workspace, IntegrationKind.SLACK, "xoxb-not-real");
        link(account);

        when(readiness.isReady(workspace)).thenReturn(true);
        when(slack.isCurrentFullMember(eq(workspace), eq(TEAM), anyString())).thenReturn(true);
        when(slack.isConnected(workspace)).thenReturn(true);
        when(slack.postAdmitted(eq(workspace), any(), any())).thenAnswer(admittedPost(call -> {
            SlackMessageService.Outgoing post = call.getArgument(1);
            posts.add(post);
            return new SlackMessageService.Posted(post.channelId(), SlackTs.ofInstant(Instant.now()));
        }));
        doAnswer(call -> session.take(
                        call.getArgument(0), call.getArgument(2), call.getArgument(4), call.getArgument(5)))
                .when(runtime)
                .post(anyString(), anyLong(), anyString(), anyString(), anyString(), any());
        logged.start();
        rootLogger().addAppender(logged);
    }

    @AfterEach
    void releaseSlackAndTheLog() {
        rootLogger().detachAppender(logged);
        logged.stop();
        reset(slack);
    }

    @UnboundEntryPoint
    @Test
    void shouldHoldAMessageOnceAndSendItsAnswerOnceWhenSlackAndTheSessionRepeatThemselves() throws Exception {
        String ts = nextTs();
        send("EvAsked", message(USER, ts, QUESTION));
        send("EvAsked", message(USER, ts, QUESTION));
        // Slack can send the message under a new event, such as after a reinstall.
        send("EvAskedAgain", message(USER, ts, QUESTION));
        handle();

        assertThat(session.messages(owner(account))).containsExactly(Map.entry(ts, QUESTION));
        assertThat(session.said).isOne();
        answer(ts);
        answer(ts);
        deliver();

        assertThat(posts).singleElement().satisfies(post -> {
            assertThat(post.channelId()).isEqualTo(DM);
            // The first answer in a direct message also says that an AI system wrote it.
            assertThat(post.text()).startsWith(ANSWER + " Hephaestus is an AI system");
        });
        assertThat(session.receipts).containsExactly("confirmed");
    }

    /** Such as an event that an earlier release took. The session has never heard of it and would answer it again. */
    @Test
    void shouldNotAskAgainWhatAnEventAskedAlready() {
        String ts = nextTs();
        var message = new SlackConversationService.DirectMessage(QUESTION, ts, ts);
        var taken = mock(EventSteps.class);
        when(taken.completed("slack.conversation.submit")).thenReturn(true);

        conversations.handleDm(receiver, TEAM, DM, USER, message, taken);
        assertThat(session.said).isZero();

        conversations.handleDm(receiver, TEAM, DM, USER, message, EventSteps.untracked());
        assertThat(session.said).isOne();
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @EnumSource(Stage.class)
    void shouldBringAnEditToTheSessionAndLetTheAnswerStand(Stage stage) throws Exception {
        String ts = ask(QUESTION);
        reach(stage, ts);

        send("EvEdited", edit(ts, EDITED));
        handle();

        assertThat(session.messages(owner(account))).containsExactly(Map.entry(ts, EDITED));
        if (stage == Stage.NOT_ANSWERED) answer(ts);
        deliver();
        assertThat(posts)
                .singleElement()
                .extracting(SlackMessageService.Outgoing::text)
                .asString()
                .startsWith(ANSWER);
        assertThat(session.receipts).containsExactly("confirmed");
        verifyNothingDeleted();
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @EnumSource(Stage.class)
    void shouldTakeADeletedMessageAndItsAnswerBack(Stage stage) throws Exception {
        String ts = ask(QUESTION);
        reach(stage, ts);

        // Slack often leaves the author out of a deletion. The answer then says whose message it was, and without an
        // answer each Mentor hears of the deletion.
        send("EvDeleted", deletion(null, ts));
        handle();
        deliver();

        assertThat(session.messages(owner(account))).isEmpty();
        switch (stage) {
            case NOT_ANSWERED -> {
                assertThat(posts).isEmpty();
                assertThat(session.receipts).isEmpty();
            }
            case ANSWER_WAITS -> {
                assertThat(posts).isEmpty();
                assertThat(session.receipts).containsExactly("failed");
            }
            case ANSWER_SENT -> {
                assertThat(posts).hasSize(1);
                verify(slack)
                        .deleteOwnMessage(
                                eq(workspace),
                                eq(TEAM),
                                eq(DM),
                                eq(answerTs()),
                                eq(ConnectionPurpose.PERSON_ERASURE),
                                any());
                return;
            }
        }
        verifyNothingDeleted();
    }

    @UnboundEntryPoint
    @Test
    void shouldAskAPersonWithoutALinkedAccountToLinkItAndKeepNothingOfTheirMessage() throws Exception {
        send("EvStranger", message(STRANGER, nextTs(), QUESTION));
        handle();
        deliver();

        assertThat(session.said).isZero();
        assertThat(posts)
                .singleElement()
                .extracting(SlackMessageService.Outgoing::text)
                .isEqualTo(SlackConversationService.NOT_LINKED);
    }

    @UnboundEntryPoint
    @Test
    void shouldSayThatAFileIsNotReadAndBringOnlyTheTextToTheSession() throws Exception {
        String ts = nextTs();
        var withFile = message(USER, ts, QUESTION).put("subtype", "file_share");
        withFile.putArray("files").addObject().put("id", "F1").put("name", "plan.pdf");
        send("EvFile", withFile);
        handle();
        deliver();

        assertThat(session.messages(owner(account))).containsExactly(Map.entry(ts, QUESTION));
        assertThat(posts)
                .singleElement()
                .extracting(SlackMessageService.Outgoing::text)
                .isEqualTo(SlackConversationService.FILE_NOT_READ);
        assertThat(session.unreadFiles).containsExactly(ts);
    }

    /** The inbox keeps no message that arrives in the pause. One that waited when the pause began goes on after it. */
    @UnboundEntryPoint
    @Test
    void shouldHoldAMessageAndWithholdAnAnswerWhileTheWorkspaceIsPausedButTakeADeletionAtOnce() throws Exception {
        String answered = ask(QUESTION);
        answer(answered);
        String waiting = nextTs();
        send("EvBeforeThePause", message(USER, waiting, EDITED));
        fixtureRows.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspace);

        send("EvInThePause", message(USER, nextTs(), QUESTION));
        send("EvDeletedInPause", deletion(null, answered));
        handle();
        deliver();

        assertThat(posts).isEmpty();
        assertThat(session.messages(owner(account))).isEmpty();
        assertThat(session.receipts).containsExactly("failed");

        fixtureRows.update("UPDATE workspace SET status = 'ACTIVE' WHERE id = ?", workspace);
        handle();
        assertThat(session.messages(owner(account))).containsExactly(Map.entry(waiting, EDITED));
    }

    /** The post can have reached Slack. Only its history can tell, and nothing is posted again. */
    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldNeverSendAnAnswerTwiceWhenSlackDoesNotSayWhatHappened(boolean found) throws Exception {
        String ts = ask(QUESTION);
        answerWithoutConfirmation(ts, found ? List.of("1798549999.000100") : List.of());
        assertThat(session.receipts).isEmpty();

        readBack();
        answer(ts);
        deliver();

        assertThat(posts).hasSize(1);
        assertThat(session.receipts).containsExactly(found ? "confirmed" : "uncertain");
    }

    /** The person deletes the question before anybody knows whether the answer is in Slack. */
    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldTakeAnAnswerOutOfSlackThatSlackConfirmsLateOrNever(boolean found) throws Exception {
        String posted = SlackTs.ofInstant(Instant.now());
        when(slack.readOwnMessages(any(), eq(ConnectionPurpose.PERSON_ERASURE), any()))
                .thenReturn(new SlackMessageService.Matches(List.of(posted), false));
        String ts = ask(QUESTION);
        answerWithoutConfirmation(ts, found ? List.of(posted) : List.of());

        send("EvDeleted", deletion(null, ts));
        handle();
        deliver();
        assertThat(session.messages(owner(account))).isEmpty();
        verifyNothingDeleted();

        readBack();
        deliver();
        assertThat(posts).hasSize(1);
        verify(slack)
                .deleteOwnMessage(
                        eq(workspace), eq(TEAM), eq(DM), eq(posted), eq(ConnectionPurpose.PERSON_ERASURE), any());
    }

    @UnboundEntryPoint
    @Test
    void shouldLetAnAnswerWaitWhileSlackRefusesTheToken() throws Exception {
        String ts = ask(QUESTION);
        refuseToken(true);
        answer(ts);
        deliver();
        assertThat(posts).isEmpty();
        assertThat(session.receipts).isEmpty();

        refuseToken(false);
        deliver();
        assertThat(posts).hasSize(1);
        assertThat(session.receipts).containsExactly("confirmed");
    }

    @UnboundEntryPoint
    @Test
    void shouldSendNothingAndKeepNoTextWhenSlackIsDisconnected() throws Exception {
        String sent = ask(QUESTION);
        reach(Stage.ANSWER_SENT, sent);
        String waiting = ask(EDITED);
        answer(waiting);

        ConnectionFixtures.disconnect(
                lifecycle,
                erasures,
                connections.findActive(workspace, IntegrationKind.SLACK).orElseThrow(),
                Cause.byAccount("DISCONNECT", "ADMIN", owner, UUID.randomUUID().toString(), null),
                strategy);
        send("EvAfterTheEnd", message(USER, nextTs(), QUESTION));
        handle();
        deliver();

        assertThat(posts).hasSize(1);
        assertThat(session.messages(owner(account))).isEmpty();
        assertThat(session.said)
                .as("a message after the end reaches no session")
                .isEqualTo(2);
        assertNoWordsLeft();
    }

    /** The sessions have their own backup. An older one holds the messages that the disconnect erased. */
    @UnboundEntryPoint
    @Test
    void shouldEraseTheMessagesAgainThatAnOlderBackupOfTheSessionBringsBack() throws Exception {
        String ts = ask(QUESTION);
        var connection =
                connections.findActive(workspace, IntegrationKind.SLACK).orElseThrow();
        ConnectionFixtures.disconnect(
                lifecycle,
                erasures,
                connection,
                Cause.byAccount("DISCONNECT", "ADMIN", owner, UUID.randomUUID().toString(), null),
                strategy);
        assertThat(session.messages(owner(account))).isEmpty();
        Objects.requireNonNull(session.held.get(owner(account))).put(ts, QUESTION);

        // Recovery opens no transaction, so this must not either.
        assertThat(restored.disconnectAgain(workspace, connection.getId(), Instant.now()))
                .as("the database has nothing left to erase")
                .isFalse();

        assertThat(session.messages(owner(account))).isEmpty();
    }

    @UnboundEntryPoint
    @Test
    void shouldKeepNoTextOfAnErasedPerson() throws Exception {
        String sent = ask(QUESTION);
        reach(Stage.ANSWER_SENT, sent);
        String answerTs = answerTs();
        String waiting = ask(EDITED);
        answer(waiting);
        long administrator = Objects.requireNonNull(
                persistInstanceAdmin("Erasure administrator").getId());

        UUID request =
                personData.preview(administrator, account, List.of()).request().getId();
        personData.requestErasure(request, administrator, true, false);
        personData.run(request);
        // The erasure waits until the sent answer is out of Slack and the waiting one can no longer go there.
        assertThat(personData.get(request).request().getWaitingFor())
                .isEqualTo(PersonDataRequest.WaitingFor.SLACK_REPLY_DELETION);
        deliver();
        personData.run(request);

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(posts).hasSize(1);
        assertThat(session.messages(owner(account))).isEmpty();
        assertThat(session.erased).contains(owner(account));
        verify(slack).deleteOwnMessage(eq(workspace), eq(TEAM), eq(DM), eq(answerTs), any(), any());
        assertNoWordsLeft();
    }

    /** Another person has an answer with the same number, and the person has a later one that rests on nothing deleted. */
    @UnboundEntryPoint
    @Test
    void shouldNotSendAWaitingAnswerThatTheSessionRemovedButSendTheOthers() throws Exception {
        String ts = ask(QUESTION);
        String other = ask(EDITED);
        refuseToken(true);
        answer(ts);
        answer(other);
        deliver();

        removed(owner, "reply:" + number(other));
        removed(account, "reply:" + number(ts));
        removed(account, "reply:" + number(ts));
        refuseToken(false);
        deliver();

        assertThat(posts).hasSize(1);
        assertThat(session.receipts).containsExactly("failed", "confirmed");
        assertWithdrawn(ts);
        assertThat(noticeOf(other)).containsEntry("state", "DONE");
        verifyNothingDeleted();
    }

    /** The answer looked at no thread, so only the session is asked about the deleted one. */
    @UnboundEntryPoint
    @Test
    void shouldSendAWaitingAnswerAfterTheDeletionOfAChannelMessageThatItsSessionDidNotLookAt() throws Exception {
        String ts = ask(QUESTION);
        String root = nextTs();
        long item = channelThread(root);
        refuseToken(true);
        answer(ts);
        deliver();

        var deletion =
                mapper.createObjectNode().put("subtype", "message_deleted").put("deleted_ts", root);
        send("EvChannelDeletion", deletion, "CTEAM", "channel");
        handle();
        assertThat(session.uncopied).containsExactly(Long.toString(item));
        assertThat(noticeOf(ts)).containsEntry("state", "ADMITTED");
        refuseToken(false);
        deliver();

        assertThat(posts)
                .singleElement()
                .satisfies(post -> assertThat(post.text()).startsWith(ANSWER));
        assertThat(session.receipts).containsExactly("confirmed");
        verifyNothingDeleted();
    }

    /** A monitored channel with one message, and the item that a session looks at its thread through. */
    private long channelThread(String root) {
        long connection = connections
                .findActive(workspace, IntegrationKind.SLACK)
                .orElseThrow()
                .getId();
        var slackRows = new SlackThreadTestSupport(fixtureRows, connection);
        slackRows.seedChannel(workspace, TEAM, "CTEAM", "ACTIVE");
        fixtureRows.update("UPDATE slack.channel SET consent_announced_at = now() WHERE workspace_id = ?", workspace);
        slackRows.seedMessage(workspace, TEAM, "CTEAM", root, null, "Words in the channel");
        return slackRows.seedThread(workspace, "CTEAM", root, root, 1, "{}").itemId();
    }

    /** The words of the message are gone from the session. Its call that withdraws the answer has not arrived yet. */
    @UnboundEntryPoint
    @Test
    void shouldNeverSendAnAnswerThatOnlyTheSessionKnowsIsGoneButSendTheOthers() throws Exception {
        String gone = ask(QUESTION);
        String other = ask(EDITED);
        answer(gone);
        answer(other);
        session.answers(owner(account)).remove("reply:" + number(gone));

        deliver();
        deliver();
        assertThat(posts).isEmpty();
        assertThat(session.receipts).isEmpty();
        assertThat(noticeOf(gone)).containsEntry("state", "ADMITTED");

        removed(account, "reply:" + number(gone));
        deliver();
        assertThat(posts).hasSize(1);
        assertThat(session.receipts).containsExactly("failed", "confirmed");
        assertWithdrawn(gone);
        verifyNothingDeleted();
    }

    /** The call of a turn that started again never gets a message in the session, and no removal names it. */
    @UnboundEntryPoint
    @Test
    void shouldStopWaitingForAnAnswerThatTheSessionNeverStores() throws Exception {
        String never = ask(QUESTION);
        String other = ask(EDITED);
        answer(never);
        answer(other);
        session.answers(owner(account)).remove("reply:" + number(never));

        for (int look = 0; look < 10; look++) deliver();

        assertThat(posts).hasSize(1);
        assertWithdrawn(never);
        assertThat(noticeOf(other)).containsEntry("state", "DONE");
    }

    /** The turn lost a source and answered again under the same name. The first call can still wait here. */
    @UnboundEntryPoint
    @Test
    void shouldSendOnlyTheAnswerThatTheSessionHolds() throws Exception {
        String ts = ask(QUESTION);
        answer(ts);
        session.answers(owner(account)).put("reply:" + number(ts), "Other words");
        deliver();

        assertThat(posts).isEmpty();
        assertThat(session.receipts).containsExactly("failed");
        assertWithdrawn(ts);
    }

    /** The erasure commits in the session while the server prepares the post, or while the post is on its way. */
    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldNotLeaveAnAnswerInSlackThatGoesDuringItsPost(boolean onItsWay) throws Exception {
        String ts = ask(QUESTION);
        answer(ts);
        String name = "reply:" + number(ts);
        doAnswer(call -> {
                    if (!onItsWay) session.answers(owner(account)).remove(name);
                    return admittedPost(admitted -> {
                                SlackMessageService.Outgoing post = admitted.getArgument(1);
                                posts.add(post);
                                removed(account, name);
                                return new SlackMessageService.Posted(
                                        post.channelId(), SlackTs.ofInstant(Instant.now()));
                            })
                            .answer(call);
                })
                .when(slack)
                .postAdmitted(eq(workspace), any(), any());
        deliver();

        if (!onItsWay) {
            assertThat(posts).isEmpty();
            verifyNothingDeleted();
            return;
        }
        deliver();
        assertThat(posts).hasSize(1);
        verify(slack)
                .deleteOwnMessage(
                        eq(workspace), eq(TEAM), eq(DM), eq(answerTs()), eq(ConnectionPurpose.PERSON_ERASURE), any());
    }

    @UnboundEntryPoint
    @Test
    void shouldSendAnAnswerOnceAfterTheSessionCouldNotBeAsked() throws Exception {
        String ts = ask(QUESTION);
        answer(ts);
        session.silent = true;
        deliver();
        assertThat(posts).isEmpty();
        assertThat(session.receipts).isEmpty();

        session.silent = false;
        ActionTestSupport.drain(ActionTestSupport.restarted(context), jdbc);
        deliver();
        assertThat(posts).hasSize(1);
        assertThat(session.receipts).containsExactly("confirmed");
    }

    /** The server that held the answer stopped before it wrote. */
    @UnboundEntryPoint
    @Test
    void shouldNotSendARemovedAnswerAfterARestart() throws Exception {
        String ts = ask(QUESTION);
        answer(ts);
        String lane = "slack_dm:" + workspace + ":" + DM;
        assertThat(ActionTestSupport.claimLane(jdbc, mapper, lane, context)).isPresent();

        removed(account, "reply:" + number(ts));
        assertThat(session.receipts).as("an attempt still holds the answer").isEmpty();
        ActionTestSupport.expireLease(jdbc, lane);
        ActionTestSupport.drain(ActionTestSupport.restarted(context), jdbc);

        assertThat(posts).isEmpty();
        assertThat(session.receipts).containsExactly("failed");
        assertWithdrawn(ts);
        verifyNothingDeleted();
    }

    /** Hephaestus of the account that took this person over names the answer by the earlier person. */
    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldTakeARemovedAnswerOutOfSlackOnce(boolean takenOver) throws Exception {
        String ts = ask(QUESTION);
        reach(Stage.ANSWER_SENT, ts);
        String name = "reply:" + (takenOver ? account + ":" : "") + number(ts);

        removed(account, name);
        removed(account, name);
        deliver();

        assertThat(posts).hasSize(1);
        verify(slack)
                .deleteOwnMessage(
                        eq(workspace), eq(TEAM), eq(DM), eq(answerTs()), eq(ConnectionPurpose.PERSON_ERASURE), any());
    }

    /** The session waits 15 seconds for the call that brings the answer, and the call can still arrive after that. */
    @UnboundEntryPoint
    @Test
    void shouldRefuseAnAnswerThatArrivesAfterItsRemoval() throws Exception {
        String ts = ask(QUESTION);
        removed(account, "reply:" + number(ts));
        removed(account, "reply:" + number(ts));

        assertThat(replyState(ts)).isEqualTo("refused");
        assertThat(replyState(ts)).isEqualTo("refused");
        answer(ask(EDITED));
        deliver();

        assertThat(posts).hasSize(1);
        assertThat(session.receipts).containsExactly("confirmed");
        verifyNothingDeleted();
    }

    @UnboundEntryPoint
    @Test
    void shouldFindAnAnswerWhoseCallStillRunsWhenItsRemovalArrives() throws Exception {
        String ts = ask(QUESTION);
        var removal = new AtomicReference<CompletableFuture<Void>>();
        transactions.executeWithoutResult(status -> {
            assertThat(replyState(ts)).isEqualTo("pending");
            var running = CompletableFuture.runAsync(() -> removed(account, "reply:" + number(ts)));
            removal.set(running);
            await().atMost(Duration.ofSeconds(20))
                    .until(() -> running.isDone()
                            || Boolean.TRUE.equals(fixtureRows.queryForObject(
                                    "SELECT EXISTS (SELECT 1 FROM pg_locks WHERE locktype = 'advisory' AND NOT granted)",
                                    Boolean.class)));
        });
        Objects.requireNonNull(removal.get()).get(20, TimeUnit.SECONDS);
        deliver();

        assertThat(posts).isEmpty();
        assertWithdrawn(ts);
    }

    /** The session says that a message is gone, as its call arrives at the server. */
    private void removed(long person, String message) {
        var body = mapper.createObjectNode().put("op", "removed").put("key", "removed/" + message);
        body.putObject("request")
                .put("session", "personal:" + workspace + "/" + person)
                .put("conversation", "main")
                .put("message", message)
                .put("tool", true);
        session.answers(owner(person)).remove(message);
        var door = context.getBeansOfType(SessionCallbacks.class).values().stream()
                .filter(callbacks -> callbacks.kind().equals("personal"))
                .findFirst()
                .orElseThrow();
        var binding = new SessionCallbacks.Binding(workspace, owner(person), person, 1, "PERSONAL");
        assertThat(door.invoke(binding, "together", body).path("ok").asBoolean())
                .isTrue();
    }

    private int number(String ts) {
        return numbers.computeIfAbsent(ts, ignored -> numbers.size() + 1);
    }

    private Map<String, @Nullable Object> noticeOf(String ts) {
        return fixtureRows.queryForMap("""
                SELECT state, stop_reason, payload, readback_ref FROM agent_action
                WHERE workspace_id = ? AND kind = 'SLACK_NOTICE' AND position(? IN idempotency_key) > 0
                """, workspace, ts);
    }

    private void assertWithdrawn(String ts) {
        assertThat(noticeOf(ts))
                .containsEntry("state", "CANCELLED")
                .containsEntry("stop_reason", "WITHDRAWN")
                .containsEntry("payload", null)
                .containsEntry("readback_ref", null);
    }

    private String ask(String text) throws GeneralSecurityException {
        String ts = nextTs();
        send("EvAsked" + ts, message(USER, ts, text));
        handle();
        assertThat(session.messages(owner(account))).containsEntry(ts, text);
        return ts;
    }

    private void reach(Stage stage, String ts) {
        if (stage == Stage.NOT_ANSWERED) return;
        answer(ts);
        if (stage == Stage.ANSWER_SENT) deliver();
    }

    /** The session answers the message, as its call does in the transaction that holds the person. */
    private void answer(String ts) {
        assertThat(replyState(ts)).isEqualTo("pending");
    }

    private String replyState(String ts) {
        var reply = new SessionReplies.Reply(
                "reply:" + number(ts), "answer-" + ts.replace('.', '-'), TEAM, DM, ts, null, ANSWER);
        var answer = transactions.execute(status -> personal.reply(workspace, account, reply));
        String state = Objects.requireNonNull(answer).path("state").asString();
        if (state.equals("pending")) session.answers(owner(account)).put(reply.message(), reply.text());
        return state;
    }

    /** The connection to Slack breaks during the send. {@code shown} is what the direct message holds later. */
    private void answerWithoutConfirmation(String ts, List<String> shown) {
        doAnswer(admittedPost(call -> {
                    posts.add(call.getArgument(1));
                    throw new SlackSendException(workspace, DM, "transport_failure");
                }))
                .when(slack)
                .postAdmitted(eq(workspace), any(), any());
        when(slack.readWorkspaceMessages(eq(workspace), eq(DM), any(), anyString(), any(), anyInt()))
                .thenReturn(new SlackMessageService.Matches(shown, false));
        answer(ts);
        deliver();
    }

    private void readBack() {
        String lane = "slack_dm:" + workspace + ":" + DM;
        ActionTestSupport.due(jdbc, lane);
        ActionTestSupport.runLane(outbox, jdbc, lane);
    }

    private void refuseToken(boolean refused) {
        long connection = connections
                .findActive(workspace, IntegrationKind.SLACK)
                .orElseThrow()
                .getId();
        problems.report(connection, workspace, ConnectionProblemType.CREDENTIAL_REFUSED, !refused);
    }

    private void handle() {
        int handled = 0;
        while (events.claimAndHandle()) assertThat(++handled).isLessThan(20);
    }

    private void deliver() {
        ActionTestSupport.drain(outbox, jdbc);
    }

    private String answerTs() {
        String receipt = Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT readback_ref FROM agent_action WHERE workspace_id = ? AND kind = 'SLACK_NOTICE'",
                String.class,
                workspace));
        return mapper.readTree(receipt).path("ts").asString();
    }

    private void verifyNothingDeleted() {
        verify(slack, never()).deleteOwnMessage(anyLong(), anyString(), anyString(), anyString(), any(), any());
    }

    /** No table of the database and no line of the log has a word of the person or of the answer. */
    private void assertNoWordsLeft() {
        var database = PostgreSQLTestContainer.ownerJdbc();
        var tables = database.queryForList("""
                SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = 'public' AND c.relkind IN ('r', 'p') AND NOT c.relispartition
                """, String.class);
        for (String words : WORDS) {
            String search = tables.stream()
                    .map(table -> """
                            SELECT '%1$s' WHERE EXISTS (
                                SELECT 1 FROM public."%1$s" whole_row WHERE whole_row::text LIKE '%%%2$s%%')
                            """.formatted(table, words))
                    .collect(Collectors.joining(" UNION ALL "));
            assertThat(database.queryForList(search, String.class))
                    .as("tables with " + words)
                    .isEmpty();
        }
        assertThat(List.copyOf(logged.list))
                .extracting(SlackConversationIntegrationTest::line)
                .allSatisfy(line -> {
                    for (String words : WORDS) assertThat(line).doesNotContain(words);
                });
    }

    private static String line(ILoggingEvent event) {
        return event.getFormattedMessage()
                + event.getKeyValuePairs()
                + event.getMDCPropertyMap()
                + (event.getThrowableProxy() == null ? "" : ThrowableProxyUtil.asString(event.getThrowableProxy()));
    }

    private static Logger rootLogger() {
        return (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    }

    private String owner(long person) {
        return "session:personal:" + workspace + "/" + person;
    }

    private String nextTs() {
        return SlackTs.ofInstant(Instant.now().minusSeconds(30).plusSeconds(messages++));
    }

    private ObjectNode message(@Nullable String user, String ts, String text) {
        var message =
                mapper.createObjectNode().put("type", "message").put("ts", ts).put("text", text);
        if (user != null) message.put("user", user);
        return message;
    }

    private ObjectNode edit(String ts, String text) {
        var message = message(USER, ts, text);
        message.putObject("edited").put("user", USER).put("ts", SlackTs.ofInstant(Instant.now()));
        var event = mapper.createObjectNode().put("subtype", "message_changed");
        event.set("message", message);
        return event;
    }

    private ObjectNode deletion(@Nullable String user, String ts) {
        var event = mapper.createObjectNode().put("subtype", "message_deleted").put("deleted_ts", ts);
        if (user != null) event.set("previous_message", message(user, ts, QUESTION));
        return event;
    }

    /** Sends the event as Slack does. */
    private void send(String eventId, ObjectNode event) throws GeneralSecurityException {
        send(eventId, event, DM, "im");
    }

    private void send(String eventId, ObjectNode event, String channel, String channelType)
            throws GeneralSecurityException {
        event.put("type", "message").put("channel", channel).put("channel_type", channelType);
        if (!event.has("event_ts")) event.put("event_ts", SlackTs.ofInstant(Instant.now()));
        var envelope = mapper.createObjectNode()
                .put("type", "event_callback")
                .put("team_id", TEAM)
                .put("event_id", eventId);
        envelope.put("api_app_id", app.nativeId());
        envelope.set("event", event);
        byte[] body = mapper.writeValueAsBytes(envelope);
        String time = Long.toString(Instant.now().getEpochSecond());
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(signingSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        mac.update(("v0:" + time + ":").getBytes(StandardCharsets.UTF_8));
        http.post()
                .uri(ApiWebTestClient.root(context, app.path()))
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-Slack-Request-Timestamp", time)
                .header("X-Slack-Signature", "v0=" + HexFormat.of().formatHex(mac.doFinal(body)))
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isAccepted()
                .expectBody(Void.class);
    }

    private void link(long person) {
        var provider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseGet(() -> gitProviderRepository.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com")));
        var identity = new Identity();
        identity.setAccount(accountRepository.getReferenceById(person));
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey(USER);
        identity.setProviderTeamId(TEAM);
        identity.setLinkedVia(Identity.LinkedVia.ROSTER);
        identities.saveAndFlush(identity);
    }

    /**
     * Holds messages as {@code runtime/src/session/conversations.ts} does: an input is taken once for its key, the same key
     * with another input is a conflict, and a message without a text is gone.
     */
    private final class Session {
        private final Map<String, JsonNode> inputs = new LinkedHashMap<>();
        private final Map<String, Map<String, String>> held = new LinkedHashMap<>();
        private final Map<String, Map<String, String>> answers = new LinkedHashMap<>();
        private final List<String> receipts = new ArrayList<>();
        private final List<String> uncopied = new ArrayList<>();
        private final List<String> erased = new ArrayList<>();
        private final List<String> unreadFiles = new ArrayList<>();
        private int said;
        private boolean silent;

        Map<String, String> answers(String owner) {
            return answers.computeIfAbsent(owner, ignored -> new LinkedHashMap<>());
        }

        Map<String, String> messages(String owner) {
            return held.getOrDefault(owner, Map.of());
        }

        JsonNode take(String op, String owner, String key, JsonNode body) {
            return switch (op) {
                case "event" -> event(owner, key, body.required("body"));
                case "inspect" ->
                    page(owner, body.required("query").required("message").asString());
                case "control" -> control(owner, body.required("op").asString());
                default -> throw new AssertionError("The test runtime has no " + op);
            };
        }

        private JsonNode event(String owner, String key, JsonNode input) {
            var earlier = inputs.putIfAbsent(owner + "/" + key, input);
            if (earlier != null && !earlier.equals(input))
                return mapper.createObjectNode().put("ok", false).put("reason", "conflict");
            if (earlier == null) {
                var messages = held.computeIfAbsent(owner, ignored -> new LinkedHashMap<>());
                switch (input.required("kind").asString()) {
                    case "said" -> {
                        var message = input.required("message");
                        assertThat(message.required("conversation").asString()).isEqualTo("main");
                        messages.put(
                                message.required("nativeId").asString(),
                                message.required("text").asString());
                        if (message.path("unreadFile").booleanValue(false))
                            unreadFiles.add(message.required("nativeId").asString());
                        said++;
                    }
                    case "edited" -> {
                        String id = input.required("nativeId").asString();
                        if (input.required("text").isNull()) messages.remove(id);
                        else messages.replace(id, input.required("text").asString());
                    }
                    case "unsaid" -> {
                        assertThat(input.at("/surface/connection").asString()).isEqualTo(TEAM);
                        assertThat(input.at("/surface/channel").asString()).isEqualTo(DM);
                        messages.remove(input.required("nativeId").asString());
                    }
                    case "forget" -> {
                        assertThat(input.required("connection").asString()).isEqualTo(TEAM);
                        messages.clear();
                    }
                    case "uncopy" -> input.required("items").forEach(item -> uncopied.add(item.asString()));
                    case "receipt" -> receipts.add(input.required("state").asString());
                    default -> throw new AssertionError("The test session takes no such input");
                }
            }
            var reply = mapper.createObjectNode().put("ok", true);
            reply.putObject("value").put("position", inputs.size());
            return reply;
        }

        private JsonNode page(String owner, String id) {
            if (silent) throw new ResourceAccessException("The runtime does not answer");
            var reply = mapper.createObjectNode().put("ok", true);
            var found = reply.putObject("value")
                    .putObject("page")
                    .putObject("value")
                    .putArray("messages");
            if (messages(owner).containsKey(id)) found.addObject().put("nativeId", id);
            String answer = answers(owner).get(id);
            if (answer != null) found.addObject().put("nativeId", id).put("text", answer);
            return reply;
        }

        private JsonNode control(String owner, String op) {
            var reply = mapper.createObjectNode().put("ok", true);
            if (!op.equals("erase")) {
                reply.putObject("value").put("state", "finished").putArray("rows");
                return reply;
            }
            held.remove(owner);
            erased.add(owner);
            reply.putObject("value").put("state", "canceled");
            return reply;
        }
    }
}
