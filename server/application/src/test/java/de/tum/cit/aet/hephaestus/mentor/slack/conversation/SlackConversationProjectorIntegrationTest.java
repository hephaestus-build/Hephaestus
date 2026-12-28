package de.tum.cit.aet.hephaestus.mentor.slack.conversation;

import static de.tum.cit.aet.hephaestus.accounts.auth.oauth.VerifiedAccountClaimFixture.verifiedClaim;
import static de.tum.cit.aet.hephaestus.testconfig.SlackPostTestSupport.admittedPost;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.slack.api.model.block.MarkdownBlock;
import de.tum.cit.aet.hephaestus.accounts.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureReplyRecord;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonConversationReplies;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor.ExternalDelivery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.inbox.InboxArrivals;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.provider.slack.client.LocalSlack;
import de.tum.cit.aet.hephaestus.connections.provider.slack.credential.SlackGrants;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionState;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.action.SlackAnswerDeletions;
import de.tum.cit.aet.hephaestus.delivery.action.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.delivery.adapter.ActionPersonDataCatalog;
import de.tum.cit.aet.hephaestus.delivery.egress.EgressGuards;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextPathBuilder;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationDeletions;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerEvents;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationRedaction;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSearch;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSituation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackMessages;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackReplies;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationStatements;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnClaims;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentor.conversation.SlackMessageTime;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnCompletion;
import de.tum.cit.aet.hephaestus.mentor.feedback.ConversationFeedbackRows;
import de.tum.cit.aet.hephaestus.mentor.feedback.EarlierDecisions;
import de.tum.cit.aet.hephaestus.mentor.slack.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.mentor.slack.channel.SlackChannelActivation;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackChannelErasure;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.LocalSlackMessages;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.mentor.slack.onboarding.SlackOnboardingService;
import de.tum.cit.aet.hephaestus.mentor.slack.retention.SlackDataEraser;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.testconfig.ConversationReceipts;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.ModelLinkHosts;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import okhttp3.Call;
import okhttp3.EventListener;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;

/** Exercises admission, delivery and readback of Slack answers through the real outbox. */
class SlackConversationProjectorIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private void connectSlack(String team, Instant since) {
        var connection = new Connection(workspace.getId(), IntegrationKind.SLACK, new SlackConfig(team, null, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        jdbc.update("UPDATE connection SET activated_at=? WHERE id=?", Timestamp.from(since), connection.getId());
    }

    private static final String FEEDBACK_TEXT = "Your review explains the tradeoff.";

    @Autowired
    private ApplicationContext context;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private PeopleRegistryService people;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationTurnClaims claims;

    @Autowired
    private ConversationTurnCompletion completion;

    @Autowired
    private ConversationEntryService entries;

    @Autowired
    private ConversationContextPathBuilder paths;

    @Autowired
    private ConversationSearch searches;

    @Autowired
    private ConversationSlackMessages messages;

    @Autowired
    private ConversationRedaction redaction;

    @Autowired
    private ConversationSlackReplies replies;

    @Autowired
    private ModelLinkHosts linkHosts;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private WorkspaceSummaryQuery workspaceSummaries;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private PracticeModelTestFixtures practiceRows;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private SqlStatementCounter statements;

    private final SlackMessageService slack = mock(SlackMessageService.class);
    private final SlackReplyDeletion deletion = mock(SlackReplyDeletion.class);
    private Workspace workspace;
    private Conversation main;
    private ActionExecutor executor;
    private SlackConversationProjector projector;
    private long account;
    private int nextQuestion = 100;

    @BeforeEach
    void setup() {
        var developer = persistUser("slack-outbox");
        workspace = createWorkspace("slack-outbox", "Slack", "slack-outbox", AccountType.ORG, developer);
        account = accountId(developer);
        main = conversations.findOrCreateMain(workspace.getId(), account);
        conversations.bindSlackIdentity(workspace.getId(), main.getId(), "T1", "U1", "D9");
        when(slack.isConnected(workspace.getId())).thenReturn(true);
        executor = executorFor(slack);
        projector = new SlackConversationProjector(messages, replies, executor, owners, transactionManager);
    }

    private ActionExecutor executorFor(SlackMessageService transport) {
        return executorFor(transport, EgressGuards.open());
    }

    private ActionExecutor executorFor(SlackMessageService transport, OutboundEgressGuard guard) {
        return executorFor(transport, guard, workspaceSummaries);
    }

    private ActionExecutor executorFor(
            SlackMessageService transport, OutboundEgressGuard guard, WorkspaceSummaryQuery summaries) {
        return ActionTestSupport.withAdapter(
                context, contentFor(transport, guard, summaries).adapter(ActionKind.SLACK_POST));
    }

    private SlackMessageContent contentFor(
            SlackMessageService transport, OutboundEgressGuard guard, WorkspaceSummaryQuery summaries) {
        var beans = new StaticListableBeanFactory(Map.of("slack", transport));
        return new SlackMessageContent(
                beans.getBeanProvider(SlackMessageService.class),
                replies,
                messages,
                completion,
                linkHosts,
                mapper,
                summaries,
                guard,
                new SlackReplyRemoval(
                        new StaticListableBeanFactory(Map.of("deletion", deletion))
                                .getBeanProvider(SlackReplyDeletion.class),
                        beans.getBeanProvider(SlackMessageService.class),
                        context.getBean(MessageTeams.class),
                        context.getBean(ErasureReplyRecord.class),
                        new SimpleMeterRegistry()),
                beans.getBeanProvider(SlackOnboardingService.class),
                mock(MessageTeams.class),
                mock(SlackChannelActivation.class));
    }

    private ConversationTurnService.Submission ask(Conversation conversation, ConversationTurn.Surface surface) {
        return ask(conversation, surface, false);
    }

    private ConversationTurnService.Submission ask(
            Conversation conversation, ConversationTurn.Surface surface, boolean withFile) {
        String ts = nextQuestion++ + ".1";
        var root = conversations.require(workspace.getId(), conversation.rootId());
        String source = "slack:" + root.getSlackTeamId() + ":" + root.getSlackChannelId() + ":" + ts;
        return turns.submit(
                workspace.getId(),
                conversation.getId(),
                new ConversationTurnService.Question(
                        surface, "How are my reviews?", source, ts, null, List.of(), withFile));
    }

    private void end(ConversationTurn running, String text) {
        completion.end(
                workspace.getId(),
                running.getId(),
                running.getAttempt(),
                Objects.requireNonNull(running.getRunId()),
                new ConversationTurnCompletion.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), text)),
                        null,
                        null,
                        null,
                        null));
    }

    private void changed(ConversationTurn turn) {
        projector.turnChanged(event(turn));
    }

    /** The change that the ledger publishes for the turn as it stands now. */
    private ConversationLedgerEvents.TurnChanged event(ConversationTurn turn) {
        var now = turns.require(workspace.getId(), turn.getId());
        return new ConversationLedgerEvents.TurnChanged(
                workspace.getId(),
                now.getConversationId(),
                now.getAccountId(),
                now.getId(),
                now.getStatus(),
                now.getSurface(),
                now.getAttempt());
    }

    private String key(ConversationTurnService.Submission asked) {
        return ConversationSlackReplies.replyKey(asked.question().getId());
    }

    private UUID action(ConversationTurnService.Submission asked) {
        return replies.forQuestion(workspace.getId(), asked.question().getId()).orElseThrow();
    }

    private void attempt(ConversationTurnService.Submission asked) {
        ActionTestSupport.due(jdbc, key(asked));
        ActionTestSupport.runLane(executor, jdbc, key(asked));
    }

    private void expired(ConversationTurnService.Submission asked) {
        ActionTestSupport.expireLease(jdbc, key(asked));
    }

    private void posts() {
        posts("200.1");
    }

    private void posts(String ts) {
        doAnswer(admittedPost(invocation -> new SlackMessageService.Posted("D9", ts)))
                .when(slack)
                .postAdmitted(anyLong(), any(), any());
    }

    /**
     * The projector finds the ended turn's question with the developer's account bound as the owner of a read-only
     * transaction, as the conversation tables' owner policy needs, and wakes the outbox for its post. One statement
     * checks the owner and finds the question, so an absorption cannot commit between two of its reads, and it reads no
     * content.
     */
    @Test
    void shouldReadTheEndedTurnAsItsDeveloperInAReadOnlyTransactionWhenASlackTurnEnds() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        end(running, "Your reviews are quick.");
        var wakes = mock(ActionExecutor.class);
        var reading = new SlackConversationProjector(messages, replies, wakes, owners, transactionManager);
        var ended = event(asked.turn());

        var measured = statements.measureOwners(() -> {
            reading.turnChanged(ended);
            return asked;
        });

        assertThat(ConversationStatements.of(measured))
                .as("the projector's reads of the conversation tables")
                .singleElement()
                .satisfies(statement -> {
                    assertThat(statement.owner()).as(statement.sql()).isEqualTo(account);
                    assertThat(statement.readOnly()).as(statement.sql()).isTrue();
                    assertThat(statement.sql()).as("no content").doesNotContain("text", "payload");
                });
        verify(wakes).runNow(action(asked));
    }

    /**
     * A change that names no account, as a payload without one reads, or that names another account than the turn's,
     * wakes no post. Neither does a change whose conversation an absorption moved to another account after the change
     * was published. Polling claims the post.
     */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"no account", "another account", "owner moved after the change"})
    void shouldWakeNoPostWhenTheChangeNamesNoAccountOrNotTheTurnsOwner(String change) {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        end(running, "Your reviews are quick.");
        var ended = event(asked.turn());
        long named = switch (change) {
            case "no account" -> 0L;
            case "another account" -> ended.accountId() + 1;
            default -> ended.accountId();
        };
        if (change.equals("owner moved after the change")) {
            // An absorption moves the conversation to the claiming account; its turns and messages follow it.
            long claiming = accountId(persistUser("slack-outbox-claiming"));
            jdbc.update("UPDATE conversation SET account_id = ? WHERE id = ?", claiming, main.getId());
        }
        var wakes = mock(ActionExecutor.class);

        new SlackConversationProjector(messages, replies, wakes, owners, transactionManager)
                .turnChanged(new ConversationLedgerEvents.TurnChanged(
                        ended.workspaceId(),
                        ended.conversationId(),
                        named,
                        ended.turnId(),
                        ended.status(),
                        ended.surface(),
                        ended.attempt()));

        verifyNoInteractions(wakes);
        assertThat(replies.forQuestion(workspace.getId(), asked.question().getId()))
                .as("the post stays for the executor's poll")
                .isPresent();
    }

    @Test
    void shouldSendNoPartialAnswerAndPostTheCompleteAnswerOnlyOnce() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        changed(running);
        verifyNoInteractions(slack);
        assertThat(replies.forQuestion(workspace.getId(), asked.question().getId()))
                .isEmpty();
        end(running, "Your reviews explain their decisions.");
        posts();
        changed(running);
        changed(running);
        attempt(asked);
        verify(slack, times(1))
                .postAdmitted(
                        eq(workspace.getId()),
                        argThat(post -> {
                            var metadata = post.metadata();
                            return "D9".equals(post.channelId())
                                    && post.threadTs() == null
                                    && post.text().contains("Your reviews")
                                    && metadata != null
                                    && "hephaestus_delivery".equals(metadata.getEventType())
                                    && "answer"
                                            .equals(metadata.getEventPayload().get("kind"))
                                    && List.of(Objects.requireNonNull(
                                                    asked.question().getSlackTs()))
                                            .equals(metadata.getEventPayload().get("covers"));
                        }),
                        any());
        assertThat(replies.delivery(workspace.getId(), key(asked)))
                .isEqualTo(ConversationEntry.SlackDelivery.DELIVERED);
        assertThat(jdbc.queryForObject(
                        "SELECT payload IS NULL FROM agent_action WHERE id=?", Boolean.class, action(asked)))
                .isTrue();
    }

    @Test
    void shouldReadBackAnAcceptedReplyWhenTheAppClockIsAheadOfSlack() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        String replyTs = "200.1";
        assertThat(SlackTs.compare(replyTs, SlackTs.ofInstant(asked.question().getCreatedAt())))
                .isNegative();
        var running = claims.claim(asked.turn());
        end(running, "Complete answer");
        when(slack.postAdmitted(anyLong(), any(), any())).thenAnswer(admittedPost(invocation -> {
            throw new SlackSendException(workspace.getId(), "D9", "transport_failure");
        }));
        changed(running);
        when(slack.readWorkspaceMessages(anyLong(), eq("D9"), isNull(), anyString(), any(), eq(1)))
                .thenAnswer(call -> new SlackMessageService.Matches(
                        SlackTs.compare(call.getArgument(3), replyTs) <= 0 ? List.of(replyTs) : List.of(), false));
        attempt(asked);
        assertThat(replies.delivery(workspace.getId(), key(asked)))
                .isEqualTo(ConversationEntry.SlackDelivery.DELIVERED);
        verify(slack)
                .readWorkspaceMessages(
                        anyLong(), eq("D9"), isNull(), eq(asked.question().getSlackTs()), any(), eq(1));
        verify(slack, times(1)).postAdmitted(anyLong(), any(), any());
        assertThat(jdbc.queryForObject(
                        "SELECT slack_ts FROM conversation_entry WHERE turn_id=? AND kind='ANSWER' ORDER BY seq DESC LIMIT 1",
                        String.class,
                        running.getId()))
                .isEqualTo(replyTs);
    }

    @Test
    void shouldReadBackAfterAnExecutorCrashAtTheWriteFence() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        end(running, "Complete");
        ActionTestSupport.due(jdbc, key(asked));
        assertThat(ActionTestSupport.claimLane(jdbc, mapper, key(asked), context)
                        .orElseThrow()
                        .fence()
                        .beginWrite())
                .isTrue();
        expired(asked);
        when(slack.readWorkspaceMessages(anyLong(), anyString(), any(), anyString(), any(), eq(1)))
                .thenReturn(new SlackMessageService.Matches(List.of("200.1"), false));
        attempt(asked);
        verify(slack, never()).postAdmitted(anyLong(), any(), any());
        assertThat(replies.delivery(workspace.getId(), key(asked)))
                .isEqualTo(ConversationEntry.SlackDelivery.DELIVERED);
    }

    @Test
    void shouldWithdrawAReplyWhenTheDeveloperMovesToAnotherDmBeforeTheWrite() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        end(running, "Complete answer");
        changed(running);

        var admitted = new AtomicInteger();
        when(slack.postAdmitted(anyLong(), any(), any())).thenAnswer(admittedPost(invocation -> {
            admitted.incrementAndGet();
            return new SlackMessageService.Posted("D9", "200.1");
        }));
        var pausedSummaries = mock(WorkspaceSummaryQuery.class);
        when(pausedSummaries.findById(workspace.getId())).thenAnswer(invocation -> {
            // The first attempt has read D9 and is preparing the reply before the write fence.
            conversations.bindSlackIdentity(workspace.getId(), main.getId(), "T1", "U2", "D10");
            expired(asked);
            assertThat(ActionTestSupport.runLane(executor, jdbc, key(asked)))
                    .contains(new ActionResult.Cancelled(ActionStopReason.RECIPIENT_UNAVAILABLE));
            return Optional.empty();
        });

        var expiredExecutor = executorFor(slack, EgressGuards.open(), pausedSummaries);
        ActionTestSupport.due(jdbc, key(asked));
        assertThat(ActionTestSupport.runLane(expiredExecutor, jdbc, key(asked)))
                .hasValueSatisfying(result -> assertThat(result).isInstanceOf(ActionResult.Abandoned.class));

        assertThat(jdbc.queryForObject(
                        "SELECT slack_post_channel_id FROM conversation_entry WHERE id=?",
                        String.class,
                        asked.question().getId()))
                .isNull();
        // The fence refused the expired attempt, so no reply reached Slack.
        assertThat(admitted).hasValue(0);
        verify(slack, never()).postAdmitted(anyLong(), argThat(post -> "D10".equals(post.channelId())), any());
    }

    /** #5447: the post records the DM of its reply on the question when the write is admitted. */
    @Test
    void shouldRecordTheDmOfTheReplyOnItsQuestionBeforeTheSend() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        end(running, "Complete");
        posts();
        changed(running);
        attempt(asked);

        assertThat(jdbc.queryForMap(
                        "SELECT slack_post_team_id AS team, slack_post_channel_id AS channel FROM conversation_entry"
                                + " WHERE id=?",
                        asked.question().getId()))
                .isEqualTo(Map.of("team", "T1", "channel", "D9"));
    }

    /**
     * #5842: Slack refused the admitted send, so no reply is in the DM. The question keeps no DM, and an erasure does
     * not list the answer as one that Slack may hold. A send with an unknown outcome keeps it.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepTheRecordedDmOnlyWhileTheReplyMayBeInSlack(boolean refused) {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        end(running, "Complete");
        ActionTestSupport.due(jdbc, key(asked));
        var claim =
                ActionTestSupport.claimLane(jdbc, mapper, key(asked), context).orElseThrow();
        assertThat(claim.fence().beginWrite(() -> {
                    messages.recordDestination(
                            workspace.getId(), asked.question().getId(), "T1", "D9");
                    return true;
                }))
                .isTrue();

        assertThat(context.getBean(PersonConversationReplies.class).answersForErasure(account, List.of()))
                .isEmpty();
        ActionTestSupport.record(
                context,
                claim,
                refused
                        ? new ActionResult.Failed(ActionStopReason.REJECTED)
                        : new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));

        assertThat(jdbc.queryForObject(
                        "SELECT slack_post_channel_id FROM conversation_entry WHERE id=?",
                        String.class,
                        asked.question().getId()))
                .isEqualTo(refused ? null : "D9");
    }

    /**
     * #5447 A12: a reply whose write started went to the DM recorded before it. After a relink, the readback still looks
     * there, so it finds the reply instead of sending a second one to the new DM.
     */
    @Test
    void shouldReadBackAStartedReplyInTheDmItWentToAfterARelink() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        end(running, "Complete");
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(tx -> messages.recordDestination(
                        workspace.getId(), asked.question().getId(), "T1", "D9"));
        ActionTestSupport.due(jdbc, key(asked));
        assertThat(ActionTestSupport.claimLane(jdbc, mapper, key(asked), context)
                        .orElseThrow()
                        .fence()
                        .beginWrite())
                .isTrue();
        expired(asked);
        conversations.bindSlackIdentity(workspace.getId(), main.getId(), "T1", "U2", "D10");
        when(slack.readWorkspaceMessages(anyLong(), eq("D9"), any(), anyString(), any(), eq(1)))
                .thenReturn(new SlackMessageService.Matches(List.of("200.1"), false));

        attempt(asked);

        verify(slack).readWorkspaceMessages(anyLong(), eq("D9"), any(), anyString(), any(), eq(1));
        verify(slack, never()).readWorkspaceMessages(anyLong(), eq("D10"), any(), anyString(), any(), eq(1));
        verify(slack, never()).postAdmitted(anyLong(), any(), any());
        assertThat(replies.delivery(workspace.getId(), key(asked)))
                .isEqualTo(ConversationEntry.SlackDelivery.DELIVERED);
    }

    /**
     * #5447 A11: an erasure redacted the answer while its post was unknown, and the readback then found the reply. The
     * reply is in Slack, and its words can no longer be read, so the feedback stays unconfirmed, never absent: a
     * person's erasure lists the reply.
     */
    @Test
    void shouldKeepTheFeedbackOfAReplyUnconfirmedWhenItsAnswerWasRedactedBeforeTheReadbackFoundIt() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        UUID feedback = endWithFeedback(running);
        ActionTestSupport.due(jdbc, key(asked));
        assertThat(ActionTestSupport.claimLane(jdbc, mapper, key(asked), context)
                        .orElseThrow()
                        .fence()
                        .beginWrite())
                .isTrue();
        expired(asked);
        redaction.redact(jdbc
                .queryForList(
                        "SELECT id FROM conversation_entry WHERE turn_id=? AND kind='ANSWER'",
                        UUID.class,
                        running.getId())
                .stream()
                .map(Objects::requireNonNull)
                .toList());
        when(slack.readWorkspaceMessages(anyLong(), anyString(), any(), anyString(), any(), eq(1)))
                .thenReturn(new SlackMessageService.Matches(List.of("200.1"), true));

        assertThat(ActionTestSupport.runLane(executor, jdbc, key(asked))).isPresent();

        ConversationReceipts.awaitSettled(jdbc);
        var settled = jdbc.queryForMap(
                "SELECT f.state AS feedback, COALESCE(c.chat_readback, '-') AS readback FROM feedback f"
                        + " JOIN feedback_copy c ON c.feedback_id = f.id WHERE f.id=?",
                feedback);
        assertThat(settled.get("feedback")).isEqualTo("UNCONFIRMED");
        assertThat(settled.get("readback")).isNotEqualTo("ABSENT");
        // #5842: the timestamp stays, so that a person's erasure can delete the reply in Slack.
        assertThat(lastAnswerTimestamp(running)).isEqualTo("200.1");
    }

    /** #5842: Slack accepted the reply, and a disconnect cleared the conversation's DM before the receipt settled. */
    @Test
    void shouldKeepTheTimestampOfAReplyWhoseDmADisconnectCleared() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        end(running, "A complete answer");
        ActionTestSupport.due(jdbc, key(asked));
        var claim =
                ActionTestSupport.claimLane(jdbc, mapper, key(asked), context).orElseThrow();
        assertThat(claim.fence().beginWrite()).isTrue();
        conversations.clearSlackIdentities(workspace.getId());

        ActionTestSupport.record(
                context, claim, new ActionResult.Done("{\"channelId\":\"D9\",\"ts\":\"200.1\"}", "200.1"));

        assertThat(lastAnswerTimestamp(running)).isEqualTo("200.1");
    }

    private @Nullable String lastAnswerTimestamp(ConversationTurn turn) {
        return jdbc.queryForObject(
                "SELECT slack_ts FROM conversation_entry WHERE turn_id=? AND kind='ANSWER' ORDER BY seq DESC LIMIT 1",
                String.class,
                turn.getId());
    }

    private enum History {
        SKIPPED,
        FOUND,
        EMPTY,
        PARTIAL,
        UNREADABLE
    }

    private static Stream<Arguments> replyRecovery() {
        var withdrawn = new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
        var reread = new ActionResult.Reread(SlackMessageAdapter.REREAD);
        var delivered = new ActionResult.Done("200.1");
        return Stream.of(
                Arguments.of(false, History.SKIPPED, false, delivered),
                Arguments.of(false, History.SKIPPED, true, withdrawn),
                Arguments.of(true, History.FOUND, false, delivered),
                Arguments.of(true, History.FOUND, true, delivered),
                Arguments.of(true, History.EMPTY, false, new ActionResult.Absent(SlackMessageAdapter.REREAD, true)),
                Arguments.of(true, History.EMPTY, true, withdrawn),
                Arguments.of(true, History.PARTIAL, false, reread),
                Arguments.of(true, History.PARTIAL, true, reread),
                Arguments.of(true, History.UNREADABLE, false, reread),
                Arguments.of(true, History.UNREADABLE, true, reread));
    }

    @ParameterizedTest(name = "marker={0}, history={1}, removed={2}")
    @MethodSource("replyRecovery")
    void shouldSettleAReplyFromItsMarkerAndSlackHistory(
            boolean marked, History history, boolean removed, ActionResult expected) {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        end(claims.claim(asked.turn()), "Complete");
        var id = action(asked);
        if (marked) {
            assertThat(ActionTestSupport.claimLane(jdbc, mapper, key(asked), context)
                            .orElseThrow()
                            .fence()
                            .beginWrite())
                    .isTrue();
            expired(asked);
        }
        if (removed) entries.deleteMessage(workspace.getId(), asked.question().getId());
        switch (history) {
            case SKIPPED -> posts();
            case FOUND ->
                when(slack.readWorkspaceMessages(anyLong(), anyString(), any(), anyString(), any(), eq(1)))
                        .thenReturn(new SlackMessageService.Matches(List.of("200.1"), true));
            case EMPTY ->
                when(slack.readWorkspaceMessages(anyLong(), anyString(), any(), anyString(), any(), eq(1)))
                        .thenReturn(new SlackMessageService.Matches(List.of(), false));
            case PARTIAL ->
                when(slack.readWorkspaceMessages(anyLong(), anyString(), any(), anyString(), any(), eq(1)))
                        .thenReturn(new SlackMessageService.Matches(List.of(), true));
            case UNREADABLE ->
                when(slack.readWorkspaceMessages(anyLong(), anyString(), any(), anyString(), any(), eq(1)))
                        .thenThrow(new SlackSendException(workspace.getId(), "D9", "missing_scope"));
        }

        var result = ActionTestSupport.runLane(executor, jdbc, key(asked)).orElseThrow();
        if (expected instanceof ActionResult.Done done) {
            assertThat(result)
                    .isInstanceOfSatisfying(
                            ActionResult.Done.class,
                            actual -> assertThat(actual.providerObjectId()).isEqualTo(done.providerObjectId()));
        } else {
            assertThat(result).isEqualTo(expected);
        }

        verify(slack, times(marked ? 1 : 0))
                .readWorkspaceMessages(anyLong(), anyString(), any(), anyString(), any(), eq(1));
        verify(slack, times(!marked && !removed ? 1 : 0)).postAdmitted(anyLong(), any(), any());
        var stored = jdbc.queryForList(
                "SELECT state, write_started_at IS NOT NULL AS marked FROM agent_action WHERE id=?", id);
        switch (expected) {
            case ActionResult.Done ignored -> {
                if (removed) assertThat(stored).isEmpty();
                else assertThat(stored).containsExactly(Map.of("state", "DONE", "marked", true));
            }
            case ActionResult.Cancelled ignored -> assertThat(stored).isEmpty();
            case ActionResult.Absent ignored ->
                assertThat(stored).containsExactly(Map.of("state", "ADMITTED", "marked", false));
            case ActionResult.Reread ignored ->
                assertThat(stored).containsExactly(Map.of("state", "EXECUTING", "marked", true));
            default -> throw new AssertionError(expected);
        }
    }

    /**
     * B29: the answer's only content is feedback that the developer can no longer read. The turn did not fail, so Slack
     * gets no failure notice: the reply is withdrawn, and nothing is posted.
     */
    @Test
    void shouldWithdrawNotFailAReplyWhoseOnlySourceTheDeveloperCanNoLongerRead() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        String call = "call-" + UUID.randomUUID();
        completion.end(
                workspace.getId(),
                running.getId(),
                running.getAttempt(),
                Objects.requireNonNull(running.getRunId()),
                new ConversationTurnCompletion.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(
                                ConversationLedgerFixtures.showFeedback(
                                        ConversationLedgerFixtures.piId(),
                                        "",
                                        Map.of(call, UUID.randomUUID()),
                                        "Say why you chose the cache."),
                                ConversationLedgerFixtures.toolResult(
                                        ConversationLedgerFixtures.piId(), call, "show_feedback", "Shown", false)),
                        null,
                        null,
                        null,
                        null));
        posts();

        assertThat(ActionTestSupport.runLane(executor, jdbc, key(asked)))
                .contains(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN));
        verify(slack, never()).postAdmitted(anyLong(), any(), any());
    }

    @Test
    void shouldRetryAReplyWhenTheCallIsCancelledDuringAdmissionAndSlackHistoryIsEmpty() throws Exception {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        end(claims.claim(asked.turn()), "Complete");
        var grants = LocalSlack.grants(() -> "xoxb-test");
        var currentCall = new AtomicReference<Call>();
        var listener = new EventListener() {
            @Override
            public void callStart(Call call) {
                currentCall.set(call);
            }
        };
        var cancelFirst = new AtomicBoolean(true);
        var guard = EgressGuards.of(
                () -> {
                    // The deadline may cancel the transport while the admission transaction still owns the question
                    // lock.
                    if (cancelFirst.getAndSet(false)) currentCall.get().cancel();
                    return false;
                },
                () -> false);

        try (var slackApi = new MockWebServer()) {
            slackApi.start();
            slackApi.enqueue(new MockResponse.Builder()
                    .addHeader("Content-Type", "application/json")
                    .body("{\"ok\":true,\"messages\":[],\"has_more\":false}")
                    .build());
            slackApi.enqueue(acceptedPost());
            try (var gateway = new LocalSlackMessages(grants, LocalSlack.calls(slackApi, grants, listener))) {
                var outbox = executorFor(gateway, guard);
                assertThat(ActionTestSupport.runLane(outbox, jdbc, key(asked)))
                        .contains(new ActionResult.Reread(SlackMessageAdapter.REREAD));
                assertThat(slackApi.getRequestCount()).isZero();
                assertThat(jdbc.queryForObject(
                                "SELECT write_started_at IS NOT NULL FROM agent_action WHERE id=?",
                                Boolean.class,
                                action(asked)))
                        .isTrue();

                ActionTestSupport.due(jdbc, key(asked));
                assertThat(ActionTestSupport.runLane(outbox, jdbc, key(asked)))
                        .contains(new ActionResult.Absent(SlackMessageAdapter.REREAD, true));
                var history = Objects.requireNonNull(slackApi.takeRequest(5, TimeUnit.SECONDS));
                assertThat(history.getUrl().encodedPath()).isEqualTo("/api/conversations.history");

                ActionTestSupport.due(jdbc, key(asked));
                assertThat(ActionTestSupport.runLane(outbox, jdbc, key(asked)).orElseThrow())
                        .isInstanceOf(ActionResult.Done.class);
                var post = Objects.requireNonNull(slackApi.takeRequest(5, TimeUnit.SECONDS));
                assertThat(post.getUrl().encodedPath()).isEqualTo("/api/chat.postMessage");
                assertThat(slackApi.getRequestCount()).isEqualTo(2);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldNeverResendAnUnknownPostWhenHistoryIsUnreadableOrHasMorePages(boolean more) {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        end(running, "Complete");
        when(slack.postAdmitted(anyLong(), any(), any())).thenAnswer(admittedPost(invocation -> {
            throw new SlackSendException(workspace.getId(), "D9", "transport_failure");
        }));
        changed(running);
        if (more)
            when(slack.readWorkspaceMessages(anyLong(), anyString(), any(), anyString(), any(), eq(1)))
                    .thenReturn(new SlackMessageService.Matches(List.of(), true));
        else
            when(slack.readWorkspaceMessages(anyLong(), anyString(), any(), anyString(), any(), eq(1)))
                    .thenThrow(new SlackSendException(workspace.getId(), "D9", "missing_scope"));
        attempt(asked);
        attempt(asked);
        assertThat(replies.delivery(workspace.getId(), key(asked)))
                .isEqualTo(ConversationEntry.SlackDelivery.UNCERTAIN);
        verify(slack, times(1)).postAdmitted(anyLong(), any(), any());
    }

    @Test
    void shouldKeepTerminalDeliveryInTheOutboxAfterGenericRetention() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        end(running, "Complete");
        posts();
        changed(running);
        endedAMonthAgo(asked);
        ActionTestSupport.pruneEnded(context, Duration.ofDays(30));
        assertThat(replies.delivery(workspace.getId(), key(asked)))
                .isEqualTo(ConversationEntry.SlackDelivery.DELIVERED);
        changed(running);
        entries.deleteMessage(workspace.getId(), asked.question().getId());
        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(jdbc.queryForObject(
                                "SELECT count(*) FROM agent_action WHERE idempotency_key=?", Long.class, key(asked)))
                        .isZero());
        changed(running);
        verify(slack, times(1)).postAdmitted(anyLong(), any(), any());
    }

    @Test
    void shouldWithdrawTheReplyWhenItsQuestionIsDeletedDuringCredentialLookup() throws Exception {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        end(claims.claim(asked.turn()), "Complete reply to the deleted question");
        var grants = LocalSlack.grants(() -> {
            // The adapter has built the reply. Commit deletion before the gateway authorizes its write.
            entries.deleteMessage(workspace.getId(), asked.question().getId());
            return "xoxb-test";
        });

        try (var slackApi = new MockWebServer()) {
            slackApi.start();
            slackApi.enqueue(acceptedPost());
            try (var gateway = gateway(slackApi, grants)) {
                assertThat(ActionTestSupport.runLane(executorFor(gateway), jdbc, key(asked)))
                        .contains(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN));
            }
            assertThat(slackApi.getRequestCount()).isZero();
        }
        assertThat(replies.forQuestion(workspace.getId(), asked.question().getId()))
                .isEmpty();
    }

    /**
     * #5248: an erasure redacts the answer after the adapter read it and before the send is admitted. The admission
     * shares the tree and finds the answer gone, so this attempt sends nothing. The retry reads the turn again, finds
     * only the redacted answer, and withdraws the reply. Slack receives nothing.
     */
    @Test
    void shouldSendNoAnswerThatAnErasureRedactedAfterTheReplyReadIt() throws Exception {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        end(running, "Complete reply that an erasure removes");
        List<UUID> answers = jdbc
                .queryForList(
                        "SELECT id FROM conversation_entry WHERE turn_id=? AND kind='ANSWER'",
                        UUID.class,
                        running.getId())
                .stream()
                .map(Objects::requireNonNull)
                .toList();
        var redacted = new AtomicBoolean();
        var grants = LocalSlack.grants(() -> {
            // The adapter has built the reply. Commit the redaction before the gateway admits its write.
            if (redacted.compareAndSet(false, true))
                transactions.executeWithoutResult(status -> redaction.redact(answers));
            return "xoxb-test";
        });

        try (var slackApi = new MockWebServer()) {
            slackApi.start();
            slackApi.enqueue(acceptedPost());
            try (var gateway = gateway(slackApi, grants)) {
                var outbox = executorFor(gateway);
                assertThat(ActionTestSupport.runLane(outbox, jdbc, key(asked)))
                        .hasValueSatisfying(result -> assertThat(result).isInstanceOf(ActionResult.Abandoned.class));

                expired(asked);
                assertThat(ActionTestSupport.runLane(outbox, jdbc, key(asked)))
                        .contains(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN));
            }
            assertThat(redacted).isTrue();
            assertThat(slackApi.getRequestCount()).isZero();
        }
    }

    /**
     * #5272: the developer deletes an earlier message that the waiting reply's answer read through a search. The delete
     * redacts the answer with the message and locks their tree. The send admission shares that tree and checks the
     * answer again, so the attempt sends nothing and the retry withdraws the reply. With {@code held}, the delete is
     * still uncommitted when the admission runs; otherwise it commits after the attempt read the reply and before the
     * admission. In a thread, the answer read the main conversation, which is the root of the thread's tree.
     */
    @ParameterizedTest
    @CsvSource({"true,false", "false,false", "true,true"})
    void shouldSendNothingWhenTheDeveloperDeletesAMessageThatTheWaitingAnswerRead(boolean held, boolean inThread)
            throws Exception {
        var earlier = ask(main, ConversationTurn.Surface.SLACK);
        end(claims.claim(earlier.turn()), "Earlier answer");
        UUID read = earlier.question().getId();
        var where = inThread ? conversations.openThread(workspace.getId(), read) : main;
        var asked = ask(where, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        assertThat(searches.searchForTurn(
                        workspace.getId(),
                        running.getId(),
                        new ConversationSearch.SearchQuery(
                                "reviews", ConversationSearch.SearchScope.ALL, null, null, 20)))
                .extracting(ConversationSearch.SearchHit::entryId)
                .contains(read);
        end(running, "Reply that repeats the earlier message");
        Runnable delete = () -> entries.deleteMessage(workspace.getId(), read);
        var sent = new AtomicInteger();
        when(slack.postAdmitted(anyLong(), any(), any())).thenAnswer(invocation -> {
            if (!held) delete.run();
            return admittedPost(sending -> {
                        sent.incrementAndGet();
                        return new SlackMessageService.Posted("D9", "200.1");
                    })
                    .answer(invocation);
        });

        if (held) {
            var deleting = HeldTransaction.holdIn(transactions, jdbc, delete);
            var attempt = CompletableFuture.supplyAsync(() -> ActionTestSupport.runLane(executor, jdbc, key(asked)));
            deleting.commitAfter(attempt);
            assertThat(attempt.get(20, TimeUnit.SECONDS))
                    .hasValueSatisfying(result -> assertThat(result).isInstanceOf(ActionResult.Abandoned.class));
        } else {
            assertThat(ActionTestSupport.runLane(executor, jdbc, key(asked)))
                    .hasValueSatisfying(result -> assertThat(result).isInstanceOf(ActionResult.Abandoned.class));
        }
        expired(asked);
        assertThat(ActionTestSupport.runLane(executor, jdbc, key(asked)))
                .contains(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN));
        assertThat(sent).as("Slack receives nothing after the delete").hasValue(0);
    }

    @Test
    void shouldSuppressTheReplyBeforeMarkingItsWriteWhenSilentModeEngagesDuringAdmission() throws Exception {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        end(claims.claim(asked.turn()), "Complete reply");
        var actionId = action(asked);
        var grants = LocalSlack.grants(() -> "xoxb-test");
        var silentModeEngaged = new AtomicBoolean();
        var guard = EgressGuards.of(silentModeEngaged::get, () -> false);

        try (var slackApi = new MockWebServer()) {
            slackApi.start();
            slackApi.enqueue(acceptedPost());
            try (var gateway = gateway(slackApi, grants, guard)) {
                var outbox = executorFor(gateway, guard);
                var questionLock = HeldTransaction.holdIn(
                        transactions,
                        jdbc,
                        () -> jdbc.queryForObject(
                                "SELECT id FROM conversation_entry WHERE id = ? FOR UPDATE",
                                UUID.class,
                                asked.question().getId()));
                var attempt = CompletableFuture.supplyAsync(() -> ActionTestSupport.runLane(outbox, jdbc, key(asked)));
                questionLock.commitAfter(attempt, () -> silentModeEngaged.set(true));

                assertThat(attempt.get(20, TimeUnit.SECONDS))
                        .contains(new ActionResult.Cancelled(ActionStopReason.SILENCED));
                assertThat(jdbc.queryForObject(
                                "SELECT write_started_at IS NULL FROM agent_action WHERE id = ?",
                                Boolean.class,
                                actionId))
                        .as("Silent Mode must refuse the write before the outbox records its start")
                        .isTrue();
            }
            assertThat(slackApi.getRequestCount()).isZero();
        }
    }

    @Test
    void shouldScheduleTheNextPostAtOrAfterTheRecordedThrottleDeadline() throws Exception {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        end(claims.claim(asked.turn()), "Complete reply");
        var grants = LocalSlack.grants(() -> "xoxb-test");

        try (var slackApi = new MockWebServer()) {
            slackApi.start();
            slackApi.enqueue(new MockResponse.Builder()
                    .code(429)
                    .addHeader("Retry-After", "121")
                    .build());
            slackApi.enqueue(acceptedPost());
            var calls = LocalSlack.calls(slackApi, grants);
            try (var gateway = new LocalSlackMessages(grants, calls)) {
                var outbox = executorFor(gateway);
                long workspaceId = workspace.getId();
                assertThatThrownBy(() -> gateway.postAdmitted(
                                workspaceId,
                                new SlackMessageService.Outgoing("D1ABCDEFGH", null, List.of(), "First post", null),
                                () -> true))
                        .isInstanceOfSatisfying(
                                SlackSendException.class,
                                failure -> assertThat(failure.isRefusedForNow()).isTrue());
                var observation = calls.latestLimit("T1").orElseThrow();
                var deadline = Timestamp.from(Objects.requireNonNull(observation.throttledUntil()));

                assertThat(ActionTestSupport.runLane(outbox, jdbc, key(asked)))
                        .hasValueSatisfying(result -> assertThat(result).isInstanceOf(ActionResult.NotWritten.class));
                assertThat(slackApi.getRequestCount()).isOne();
                assertThat(slackApi.takeRequest().getUrl().encodedPath()).isEqualTo("/api/chat.postMessage");
                assertThat(jdbc.queryForObject("""
                                SELECT next_attempt_at >= ? AND attempts = 0 AND write_started_at IS NULL
                                FROM agent_action WHERE lane_key = ?
                                """, Boolean.class, deadline, key(asked)))
                        .isTrue();
            }
        }
    }

    @Test
    void shouldWithdrawTheReplyWhenItsQuestionIsDeletedDuringSlackBackoff() throws Exception {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        end(claims.claim(asked.turn()), "Complete reply to the deleted question");
        var grants = LocalSlack.grants(() -> "xoxb-test");

        try (var slackApi = new MockWebServer()) {
            slackApi.start();
            slackApi.enqueue(new MockResponse.Builder()
                    .code(429)
                    .addHeader("Retry-After", "1")
                    .addHeader("Content-Type", "application/json")
                    .body("{\"ok\":false,\"error\":\"ratelimited\"}")
                    .build());
            slackApi.enqueue(acceptedPost());
            try (var gateway = gateway(slackApi, grants)) {
                var outbox = executorFor(gateway);
                assertThat(ActionTestSupport.runLane(outbox, jdbc, key(asked)))
                        .contains(new ActionResult.NotWritten(SlackMessageAdapter.REREAD));
                assertThat(slackApi.getRequestCount()).isOne();
                assertThat(slackApi.takeRequest().getUrl().encodedPath()).isEqualTo("/api/chat.postMessage");

                entries.deleteMessage(workspace.getId(), asked.question().getId());
                ActionTestSupport.due(jdbc, key(asked));
                assertThat(ActionTestSupport.runLane(outbox, jdbc, key(asked)))
                        .contains(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN));
            }
            assertThat(slackApi.getRequestCount()).isOne();
        }
    }

    @Test
    void shouldWithdrawTheReplyWhenItsQuestionIsDeletedDuringTheRetryConnectionSetup() throws Exception {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        end(claims.claim(asked.turn()), "Complete reply to the deleted question");
        var grants = LocalSlack.grants(() -> "xoxb-test");
        var requests = new AtomicInteger();
        var deleted = new AtomicBoolean();
        var listener = new EventListener() {
            @Override
            public void callStart(Call call) {
                requests.incrementAndGet();
            }

            @Override
            public void connectionAcquired(Call call, okhttp3.Connection connection) {
                // The retry has its connection, and it has yet to enter the network interceptor.
                if (requests.get() == 2 && deleted.compareAndSet(false, true)) {
                    entries.deleteMessage(workspace.getId(), asked.question().getId());
                }
            }
        };

        try (var slackApi = new MockWebServer()) {
            slackApi.start();
            slackApi.enqueue(new MockResponse.Builder()
                    .code(429)
                    .addHeader("Retry-After", "0")
                    .addHeader("Connection", "close")
                    .addHeader("Content-Type", "application/json")
                    .body("{\"ok\":false,\"error\":\"ratelimited\"}")
                    .build());
            slackApi.enqueue(acceptedPost());
            try (var gateway = new LocalSlackMessages(grants, LocalSlack.calls(slackApi, grants, listener))) {
                var outbox = executorFor(gateway);
                assertThat(ActionTestSupport.runLane(outbox, jdbc, key(asked)))
                        .contains(new ActionResult.NotWritten(SlackMessageAdapter.REREAD));
                assertThat(slackApi.takeRequest().getUrl().encodedPath()).isEqualTo("/api/chat.postMessage");

                ActionTestSupport.due(jdbc, key(asked));
                var retry = ActionTestSupport.runLane(outbox, jdbc, key(asked));

                assertThat(deleted).isTrue();
                assertThat(jdbc.queryForObject(
                                "SELECT redacted_at IS NOT NULL FROM conversation_entry WHERE id = ?",
                                Boolean.class,
                                asked.question().getId()))
                        .isTrue();
                assertThat(slackApi.getRequestCount())
                        .as("the retry must not post after deletion during connection setup")
                        .isOne();
                assertThat(retry).contains(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN));
            }
        }
    }

    /**
     * #4957: a channel erasure leaves none of the channel's words in any column of any table, for any developer of the
     * workspace, and a reply that was still queued is withdrawn. The scan covers the ledger with its copied tool
     * results, the outbox's payloads and receipts, the provider inbox and the team messages alike.
     */
    @Test
    void shouldKeepNoWordsOfAnErasedSlackChannelForAnyDeveloper() {
        String words = "zebra" + UUID.randomUUID().toString().replace("-", "");
        String channel = "C1ERASED";
        var channelRows = new SlackThreadTestSupport(jdbc);
        channelRows.seedChannel(workspace.getId(), "T1", channel, "ACTIVE");
        jdbc.update(
                "INSERT INTO slack_channel_consent_event (workspace_id, slack_channel_id, to_state, created_at)"
                        + " VALUES (?, ?, 'ACTIVE', now())",
                workspace.getId(),
                channel);
        channelRows.seedMessage(workspace.getId(), "T1", channel, "100.000001", null, words);
        context.getBean(ProviderEventStore.class)
                .store(List.of(new InboxArrivals.Arrival(
                        workspace.getId(),
                        IntegrationKind.SLACK,
                        "slack.T1." + channel + ".message",
                        "slack-" + UUID.randomUUID(),
                        false,
                        ProviderEvents.details(),
                        words.getBytes(StandardCharsets.UTF_8))));
        var colleague = persistUser("slack-outbox-colleague");
        ensureMembership(workspace, colleague, Membership.WorkspaceRole.MEMBER);
        Conversation theirs = conversations.findOrCreateMain(workspace.getId(), accountId(colleague));
        conversations.bindSlackIdentity(workspace.getId(), theirs.getId(), "T1", "U2", "D10");
        posts();
        var delivered = ask(theirs, ConversationTurn.Surface.SLACK);
        var first = claims.claim(delivered.turn());
        endAfterReading(first, words);
        changed(first);
        attempt(delivered);
        var queued = ask(main, ConversationTurn.Surface.SLACK);
        var second = claims.claim(queued.turn());
        endAfterReading(second, words);
        assertThat(replies.delivery(workspace.getId(), key(delivered)))
                .isEqualTo(ConversationEntry.SlackDelivery.DELIVERED);
        assertThat(replies.delivery(workspace.getId(), key(queued))).isEqualTo(ConversationEntry.SlackDelivery.PENDING);
        assertThat(tablesHolding(words)).contains("conversation_entry", "provider_event", "slack_message");

        context.getBean(SlackChannelErasure.class).erase(workspace.getId(), channel, Instant.now());

        assertThat(tablesHolding(words)).isEmpty();
        changed(second);
        attempt(queued);
        // The erasure redacted the queued answer, so its reply is withdrawn and forgotten: only the earlier reply was
        // ever posted (#5146).
        var sent = ArgumentCaptor.forClass(SlackMessageService.Outgoing.class);
        verify(slack, times(1)).postAdmitted(anyLong(), sent.capture(), any());
        assertThat(sent.getValue().channelId()).isEqualTo("D10");
        assertThat(replies.forQuestion(workspace.getId(), queued.question().getId()))
                .isEmpty();
        assertThat(tablesHolding(words)).isEmpty();
    }

    /** One turn that reads a file, stores what it read and repeats it in its answer. */
    private void endAfterReading(ConversationTurn running, String read) {
        completion.end(
                workspace.getId(),
                running.getId(),
                running.getAttempt(),
                Objects.requireNonNull(running.getRunId()),
                new ConversationTurnCompletion.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(
                                ConversationLedgerFixtures.toolCall(
                                        ConversationLedgerFixtures.piId(),
                                        "call-read",
                                        "read",
                                        JsonNodeFactory.instance.objectNode().put("path", "slack/channel.md")),
                                ConversationLedgerFixtures.toolResult(
                                        ConversationLedgerFixtures.piId(), "call-read", "read", read, false),
                                ConversationLedgerFixtures.answer(
                                        ConversationLedgerFixtures.piId(), "It said " + read + ".")),
                        null,
                        null,
                        null,
                        null));
    }

    /**
     * The tables with a column that holds the words, as text or as bytes. The schema owner reads them, because row
     * security hides other people's rows from the application role.
     */
    private List<String> tablesHolding(String words) {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        var probes = owner.queryForList("""
                        SELECT c.table_name AS name, c.column_name AS col, c.data_type AS type
                        FROM information_schema.columns c
                        JOIN information_schema.tables t USING (table_schema, table_name)
                        WHERE c.table_schema = 'public' AND t.table_type = 'BASE TABLE'
                        """).stream()
                .map(column -> {
                    String name = "\"" + column.get("col") + "\"";
                    String holds = "bytea".equals(column.get("type"))
                            ? "position(convert_to(w.v, 'UTF8') in " + name + ") > 0"
                            : "strpos(" + name + "::text, w.v) > 0";
                    return "SELECT '" + column.get("name") + "' AS name FROM w WHERE EXISTS (SELECT 1 FROM \""
                            + column.get("name") + "\" WHERE " + holds + ")";
                })
                .toList();
        return owner
                .queryForList(
                        "WITH w(v) AS (SELECT ?::text) SELECT DISTINCT name FROM (" + String.join(" UNION ALL ", probes)
                                + ") holding ORDER BY name",
                        String.class,
                        words)
                .stream()
                .map(String::valueOf)
                .toList();
    }

    @Test
    void shouldTurnLinkAndMediaPreviewsOffWhenAReplyIsPosted() throws Exception {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        end(claims.claim(asked.turn()), "See <https://example.test/item> and https://example.test/figure.png");
        var grants = LocalSlack.grants(() -> "xoxb-test");

        try (var slackApi = new MockWebServer()) {
            slackApi.start();
            slackApi.enqueue(acceptedPost());
            try (var gateway = gateway(slackApi, grants)) {
                assertThat(ActionTestSupport.runLane(executorFor(gateway), jdbc, key(asked))
                                .orElseThrow())
                        .isInstanceOf(ActionResult.Done.class);
            }

            var post = Objects.requireNonNull(slackApi.takeRequest(5, TimeUnit.SECONDS));
            assertThat(post.getUrl().encodedPath()).isEqualTo("/api/chat.postMessage");
            assertThat(Objects.requireNonNull(post.getBody()).utf8().split("&"))
                    .contains("unfurl_links=0", "unfurl_media=0");
        }
    }

    @Test
    void shouldNotResendTheReplyWhenSlackReturns503AfterItsQuestionIsDeleted() throws Exception {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        end(claims.claim(asked.turn()), "Complete reply to the deleted question");
        var grants = LocalSlack.grants(() -> "xoxb-test");
        var firstRequest = new AtomicBoolean(true);

        try (var slackApi = new MockWebServer()) {
            slackApi.setDispatcher(new Dispatcher() {
                @Override
                public MockResponse dispatch(RecordedRequest request) {
                    if (!firstRequest.getAndSet(false)) return acceptedPost();
                    entries.deleteMessage(workspace.getId(), asked.question().getId());
                    return new MockResponse.Builder()
                            .code(503)
                            .addHeader("Retry-After", "0")
                            .build();
                }
            });
            slackApi.start();
            try (var gateway = gateway(slackApi, grants)) {
                var result = ActionTestSupport.runLane(executorFor(gateway), jdbc, key(asked));

                assertThat(slackApi.getRequestCount())
                        .as("one outbox admission must issue one Slack request")
                        .isOne();
                assertThat(slackApi.takeRequest().getUrl().encodedPath()).isEqualTo("/api/chat.postMessage");
                assertThat(jdbc.queryForObject(
                                "SELECT redacted_at IS NOT NULL FROM conversation_entry WHERE id = ?",
                                Boolean.class,
                                asked.question().getId()))
                        .isTrue();
                assertThat(result).contains(new ActionResult.Reread(SlackMessageAdapter.REREAD));
            }
        }
    }

    private static LocalSlackMessages gateway(MockWebServer slackApi, SlackGrants grants) {
        return gateway(slackApi, grants, EgressGuards.open());
    }

    private static LocalSlackMessages gateway(MockWebServer slackApi, SlackGrants grants, OutboundEgressGuard guard) {
        return new LocalSlackMessages(grants, LocalSlack.calls(slackApi, grants), guard);
    }

    private static MockResponse acceptedPost() {
        return new MockResponse.Builder()
                .addHeader("Content-Type", "application/json")
                .body("{\"ok\":true,\"channel\":\"D9\",\"ts\":\"200.1\"}")
                .build();
    }

    @Test
    void shouldTakeAnAnswerBackOnceWhenItsQuestionIsDeletedDuringTheSettlement() throws Exception {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        answer(asked);
        var claim =
                ActionTestSupport.claimLane(jdbc, mapper, key(asked), context).orElseThrow();
        assertThat(claim.fence().beginWrite(() -> {
                    messages.recordDestination(
                            workspace.getId(), asked.question().getId(), "T1", "D9");
                    return true;
                }))
                .isTrue();
        var unknown = new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED);
        var ending =
                HeldTransaction.holdIn(transactions, jdbc, () -> ActionTestSupport.record(context, claim, unknown));
        // Tests run durable listeners inline, so this future includes the cleanup after redaction commits.
        var redaction = CompletableFuture.runAsync(
                () -> entries.deleteMessage(workspace.getId(), asked.question().getId()));
        ending.commitAfter(redaction);
        redaction.get(20, TimeUnit.SECONDS);
        assertThat(jdbc.queryForList(
                        "SELECT id, state, wanted, wanted_revision FROM agent_action WHERE idempotency_key=?",
                        key(asked)))
                .singleElement()
                .satisfies(removal -> assertThat(removal)
                        .containsEntry("id", claim.id())
                        .containsEntry("state", "ADMITTED")
                        .containsEntry("wanted", "GONE")
                        .containsEntry("wanted_revision", 2));
        verifyNoInteractions(slack);
    }

    /** A developer's delete or a Slack disconnect removes the question, and the lane withdraws its pending reply. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldWithdrawThePendingReplyAndSendNothingWhenItsQuestionIsRemoved(boolean disconnect) {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        end(running, "Private complete answer");
        var id = action(asked);

        if (disconnect) context.getBean(SlackDataEraser.class).eraseWorkspace(workspace.getId());
        else entries.deleteMessage(workspace.getId(), asked.question().getId());
        attempt(asked);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action WHERE id=?", Long.class, id))
                .isZero();
        verifyNoInteractions(slack);
    }

    /**
     * #5244: three answers posted in one second, one of them in the thread under the deleted question. The later answers
     * read the deleted question, so the app erases them too, but their own questions stay and so do they in Slack.
     */
    @Test
    void shouldDeleteOnlyTheAnswerOfTheDeletedQuestionFromSlack() {
        var deleted = ask(main, ConversationTurn.Surface.SLACK);
        String first = answered(deleted, slackTime(Duration.ofMinutes(1), 1));
        var other = ask(main, ConversationTurn.Surface.SLACK);
        String second = answered(other, slackTime(Duration.ofMinutes(1), 2));
        var thread =
                conversations.openThread(workspace.getId(), deleted.question().getId());
        String third = answered(ask(thread, ConversationTurn.Surface.SLACK), slackTime(Duration.ofMinutes(1), 3));
        var inSlack = new ArrayList<>(List.of(first, second, third));

        entries.deleteMessage(workspace.getId(), deleted.question().getId());
        deleteFromSlack(inSlack, new ActionResult.Done(null));
        assertThat(inSlack).containsExactly(second, third);

        entries.deleteMessage(workspace.getId(), other.question().getId());
        deleteFromSlack(inSlack, new ActionResult.Done(null));
        assertThat(inSlack).containsExactly(third);
    }

    /** Each end holds the conversation before its action, and links its own answer. */
    @Test
    void shouldEndTwoRepliesOfOneConversationThatMeet() {
        var one = ask(main, ConversationTurn.Surface.SLACK);
        answer(one);
        var other = ask(main, ConversationTurn.Surface.SLACK);
        answer(other);

        meetings.meet(endOfThePost(one, "200.1"), endOfThePost(other, "200.2"));

        assertThat(replies.delivery(workspace.getId(), key(one))).isEqualTo(ConversationEntry.SlackDelivery.DELIVERED);
        assertThat(replies.delivery(workspace.getId(), key(other)))
                .isEqualTo(ConversationEntry.SlackDelivery.DELIVERED);
    }

    /** The claim merges the conversation into the one of the claiming account, and holds both before the action. */
    @ParameterizedTest(name = "the claim is first: {0}")
    @ValueSource(booleans = {false, true})
    void shouldEndAReplyThatMeetsTheClaimOfItsAccount(boolean claimFirst) {
        var identity = identities.findActiveByAccountId(account).getFirst();
        var verified = PersonIdentity.of(
                identity.getProviderId(), identity.getProviderUserKey(), identity.getProviderTeamId());
        var claimer = persistAccount("Claiming developer");
        long claiming = Objects.requireNonNull(claimer.getId());
        // A write to a conversation needs the developer's linked sign-in.
        var signIn = new Identity();
        signIn.setAccount(claimer);
        signIn.setProviderId(Objects.requireNonNull(ensureGitLabProvider().getId()));
        signIn.setProviderUserKey("claiming-developer");
        identities.save(signIn);
        conversations.findOrCreateMain(workspace.getId(), claiming);
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        answer(asked);
        Tx<Boolean> end = endOfThePost(asked, "200.1");
        Tx<Boolean> claim = Tx.stopping(
                () -> {
                    people.absorbUnclaimed(verifiedClaim(claiming, account, verified));
                    return true;
                },
                "UPDATE agent_action AS moved");

        if (claimFirst) meetings.meet(claim, end);
        else meetings.meet(end, claim);

        assertThat(replies.delivery(workspace.getId(), key(asked)))
                .isEqualTo(ConversationEntry.SlackDelivery.DELIVERED);
        assertThat(jdbc.queryForObject(
                        "SELECT subject_account_id FROM agent_action WHERE idempotency_key = ?",
                        Long.class,
                        key(asked)))
                .isEqualTo(claiming);
    }

    private Tx<Boolean> endOfThePost(ConversationTurnService.Submission asked, String ts) {
        var attempt =
                ActionTestSupport.claimLane(jdbc, mapper, key(asked), context).orElseThrow();
        assertThat(attempt.fence().beginWrite()).isTrue();
        String receipt = mapper.writeValueAsString(new SlackMessageContent.Receipt("D9", ts, null));
        return Tx.stopping(
                () -> {
                    ActionTestSupport.record(context, attempt, new ActionResult.Done(receipt));
                    return true;
                },
                "ORDER BY c.id FOR SHARE");
    }

    /** The later answer read the deleted question, so the app erases it, and Slack never told where it is. */
    @ParameterizedTest(name = "deleted during the post: {0}")
    @ValueSource(booleans = {false, true})
    void shouldLookForAnUnconfirmedAnswerWhoseQuestionIsDeletedAfterAnEarlierOne(boolean during) {
        var earlier = ask(main, ConversationTurn.Surface.SLACK);
        answered(earlier, slackTime(Duration.ofMinutes(1), 1));
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        answer(asked);
        if (during)
            losesThePost(
                    asked,
                    () -> entries.deleteMessage(
                            workspace.getId(), earlier.question().getId()));
        else {
            losesThePost(asked);
            entries.deleteMessage(workspace.getId(), earlier.question().getId());
        }
        assertThat(jdbc.queryForObject(
                        "SELECT bool_and(redacted_at IS NOT NULL) FROM conversation_entry WHERE turn_id=? AND kind='ANSWER'",
                        Boolean.class,
                        asked.turn().getId()))
                .isTrue();

        entries.deleteMessage(workspace.getId(), asked.question().getId());

        assertThat(jdbc.queryForList(
                        "SELECT wanted FROM agent_action WHERE idempotency_key=?", String.class, key(asked)))
                .containsExactly("GONE");
    }

    @ParameterizedTest(name = "posted {0} minutes ago")
    @CsvSource({"1430, true", "1450, false"})
    void shouldDeleteTheAnswerFromSlackOnlyWithinADayOfItsPost(int minutes, boolean deletes) {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        String ts = answered(asked, slackTime(Duration.ofMinutes(minutes), 1));

        entries.deleteMessage(workspace.getId(), asked.question().getId());

        assertThat(deletions(asked)).isEqualTo(deletes ? List.of(locator(asked, ts)) : List.of());
    }

    @Test
    void shouldDeleteEveryRecentAnswerFromSlackWhenTheWholeConversationIsDeleted() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        String ts = answered(asked, slackTime(Duration.ofMinutes(1), 1));
        var other = ask(main, ConversationTurn.Surface.SLACK);
        String otherTs = answered(other, slackTime(Duration.ofMinutes(1), 2));

        context.getBean(ConversationDeletions.class).delete(workspace.getId(), account);

        assertThat(deletions(asked)).containsExactly(locator(asked, ts));
        assertThat(deletions(other)).containsExactly(locator(other, otherTs));
    }

    /** A long conversation is deleted in several events, and the answer can be in an earlier one than its question. */
    @Test
    void shouldDeleteTheAnswerFromSlackWhenAnEventNamesOnlyTheAnswer() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        String ts = answered(asked, slackTime(Duration.ofMinutes(1), 1));
        UUID answer = jdbc.queryForObject(
                "SELECT id FROM conversation_entry WHERE turn_id=? AND kind='ANSWER'",
                UUID.class,
                asked.turn().getId());
        erase(asked, Instant.now());

        forget(Objects.requireNonNull(answer));

        assertThat(deletions(asked)).containsExactly(locator(asked, ts));
    }

    /** The ledger event of a delete can run hours later: the age of the answer counts at the delete. */
    @ParameterizedTest(name = "deleted {0} minutes after the post")
    @CsvSource({"1439, true", "1440, false"})
    void shouldMeasureTheDayOfTheAnswerAtTheDeleteWhenItsEventRunsLate(int minutes, boolean deletes) {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        String ts = answered(asked, slackTime(Duration.ofHours(30), 0));
        erase(asked, Objects.requireNonNull(SlackMessageTime.toInstant(ts)).plus(Duration.ofMinutes(minutes)));

        forget(asked.question().getId());

        assertThat(deletions(asked)).isEqualTo(deletes ? List.of(locator(asked, ts)) : List.of());
    }

    /** A disconnect erases every question, and its event can run after the next connect gave the conversation a DM. */
    @ParameterizedTest(name = "connected again: {0}")
    @ValueSource(booleans = {false, true})
    void shouldLeaveTheAnswerInSlackWhenItsQuestionWasErasedBeforeTheConnection(boolean connectedAgain) {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        String ts = answered(asked, slackTime(Duration.ofMinutes(10), 1));
        var erased = Instant.now().minus(Duration.ofMinutes(5));
        erase(asked, erased);
        connectSlack("T1", erased.plus(connectedAgain ? Duration.ofMinutes(1) : Duration.ofMinutes(-1)));

        forget(asked.question().getId());
        var inSlack = new ArrayList<>(List.of(ts));
        deleteFromSlack(
                inSlack,
                connectedAgain ? new ActionResult.Cancelled(ActionStopReason.WITHDRAWN) : new ActionResult.Done(null));

        assertThat(inSlack).isEqualTo(connectedAgain ? List.of(ts) : List.of());
    }

    /** The outbox forgets the reply of an erased answer, and the question can still be deleted afterwards. */
    @Test
    void shouldKeepTheTimestampOfAnErasedAnswerForTheDeleteOfItsQuestion() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        String ts = answered(asked, slackTime(Duration.ofMinutes(1), 1));
        UUID answer = jdbc.queryForObject(
                "UPDATE conversation_entry SET redacted_at=now(),text='',slack_ts=NULL"
                        + " WHERE turn_id=? AND kind='ANSWER' RETURNING id",
                UUID.class,
                asked.turn().getId());

        forget(Objects.requireNonNull(answer));

        assertThat(replies.forQuestion(workspace.getId(), asked.question().getId()))
                .isEmpty();
        assertThat(lastAnswerTimestamp(asked.turn())).isEqualTo(ts);
        assertThat(deletions(asked)).isEmpty();

        entries.deleteMessage(workspace.getId(), asked.question().getId());

        assertThat(deletions(asked)).containsExactly(locator(asked, ts));
    }

    /** The delete commits after Slack got the post: its receipt, or the read after a lost response, names the reply. */
    @ParameterizedTest(name = "lost response: {0}")
    @ValueSource(booleans = {false, true})
    void shouldDeleteTheAnswerFromSlackWhenItsQuestionIsDeletedDuringThePost(boolean lost) {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        answer(asked);
        String ts = slackTime(Duration.ZERO, 1);
        when(slack.postAdmitted(anyLong(), any(), any())).thenAnswer(admittedPost(invocation -> {
            entries.deleteMessage(workspace.getId(), asked.question().getId());
            if (lost) throw new SlackSendException(workspace.getId(), "D9", "transport_failure");
            return new SlackMessageService.Posted("D9", ts);
        }));
        when(slack.readWorkspaceMessages(anyLong(), anyString(), any(), anyString(), any(), eq(1)))
                .thenReturn(new SlackMessageService.Matches(List.of(ts), false));

        attempt(asked);
        if (lost) {
            assertThat(deletions(asked)).isEmpty();
            attempt(asked);
        }

        assertThat(deletions(asked)).containsExactly(locator(asked, ts));
        var inSlack = new ArrayList<>(List.of(ts));
        deleteFromSlack(inSlack, new ActionResult.Done(null));

        assertThat(inSlack).isEmpty();
        assertThat(jdbc.queryForMap("SELECT state, wanted, seen FROM agent_action WHERE idempotency_key=?", key(asked)))
                .containsEntry("state", "DONE")
                .containsEntry("wanted", "GONE")
                .containsEntry("seen", "GONE");
    }

    @Test
    void shouldDeleteTheNoteOfAFailedAnswerFromSlackWithItsQuestion() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        completion.end(
                workspace.getId(),
                running.getId(),
                running.getAttempt(),
                Objects.requireNonNull(running.getRunId()),
                new ConversationTurnCompletion.Ending(
                        ConversationTurn.Status.FAILED, List.of(), "unavailable", null, null, null));
        String ts = slackTime(Duration.ofMinutes(1), 1);
        posts(ts);
        attempt(asked);

        entries.deleteMessage(workspace.getId(), asked.question().getId());

        assertThat(deletions(asked)).containsExactly(locator(asked, ts));
    }

    /**
     * Slack got the post or not, and no read could tell. The delete of the question looks for the answer in the DM, and
     * a second delete event asks for nothing more. The row of the post becomes the row of its removal.
     */
    @ParameterizedTest(name = "deleted during the post: {0}")
    @ValueSource(booleans = {false, true})
    void shouldFindTheAnswerThatNobodyConfirmedAndDeleteItWithItsQuestion(boolean during) {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        answer(asked);
        String ts = slackTime(Duration.ZERO, 1);
        UUID post = action(asked);
        when(slack.postAdmitted(anyLong(), any(), any())).thenAnswer(admittedPost(_ -> {
            if (during)
                entries.deleteMessage(workspace.getId(), asked.question().getId());
            throw new SlackSendException(workspace.getId(), "D9", "transport_failure");
        }));
        when(slack.readWorkspaceMessages(anyLong(), anyString(), any(), anyString(), any(), eq(1)))
                .thenReturn(new SlackMessageService.Matches(List.of(ts, ts), false));
        attempt(asked);
        attempt(asked);
        var inTheDm = new SlackMessageService.History(
                workspace.getId(),
                "T1",
                "D9",
                null,
                Objects.requireNonNull(asked.question().getSlackTs()));
        when(slack.readOwnMessages(eq(inTheDm), eq(ConnectionPurpose.PERSON_ERASURE), any()))
                .thenReturn(new SlackMessageService.Matches(List.of(ts), false));

        if (!during) entries.deleteMessage(workspace.getId(), asked.question().getId());

        assertThat(replies.delivery(workspace.getId(), key(asked)))
                .as("a removal is no delivery")
                .isNull();
        var inSlack = new ArrayList<>(List.of(ts));
        deleteFromSlack(inSlack, new ActionResult.Done(null));
        assertThat(inSlack).isEmpty();
        forget(asked.question().getId());
        assertThat(jdbc.queryForMap(
                        "SELECT id, state, seen, wanted_revision FROM agent_action WHERE idempotency_key=?",
                        key(asked)))
                .containsEntry("id", post)
                .containsEntry("state", "DONE")
                .containsEntry("seen", "GONE")
                .containsEntry("wanted_revision", 2);
    }

    /** A post reached Slack before its action ended, so a later delete finds no answer that is young enough. */
    @ParameterizedTest(name = "deleted {0} minutes after the post ended")
    @CsvSource({"1430, true", "1450, false"})
    void shouldLookForAnUnconfirmedAnswerOnlyWithinADayOfItsPost(int minutes, boolean looks) {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        answer(asked);
        losesThePost(asked);
        erase(asked, Instant.now().plus(Duration.ofMinutes(minutes)));

        forget(asked.question().getId());

        assertThat(jdbc.queryForList(
                        "SELECT wanted FROM agent_action WHERE idempotency_key=?", String.class, key(asked)))
                .isEqualTo(looks ? List.of("GONE") : List.of());
    }

    /** No message carries such a key, so a complete read without a match proves nothing. */
    @Test
    void shouldNotLookForAnUnconfirmedAnswerThatCarriesNoDeliveryKey() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        answer(asked);
        rewrite(asked, "delivery_key", "'v0:' || delivery_key");
        losesThePost(asked);

        entries.deleteMessage(workspace.getId(), asked.question().getId());

        assertThat(replies.forQuestion(workspace.getId(), asked.question().getId()))
                .isEmpty();
    }

    /** Without the message that opened the thread, a read of the DM would take the answer for gone. */
    @Test
    void shouldNotLookForAnUnconfirmedAnswerWhenItsThreadIsUnknown() {
        var opened = ask(main, ConversationTurn.Surface.SLACK);
        answered(opened, slackTime(Duration.ofMinutes(1), 1));
        var thread =
                conversations.openThread(workspace.getId(), opened.question().getId());
        var asked = ask(thread, ConversationTurn.Surface.SLACK);
        answer(asked);
        losesThePost(asked);
        jdbc.update(
                "UPDATE conversation_entry SET slack_ts=NULL WHERE id=?",
                opened.question().getId());

        entries.deleteMessage(workspace.getId(), asked.question().getId());

        assertThat(replies.forQuestion(workspace.getId(), asked.question().getId()))
                .isEmpty();
    }

    /** A post stays known while its question does. A removal has no question left, so it goes with the other actions. */
    @Test
    void shouldForgetAnEndedRemovalAfterGenericRetention() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        String ts = answered(asked, slackTime(Duration.ofMinutes(1), 1));
        entries.deleteMessage(workspace.getId(), asked.question().getId());
        deleteFromSlack(new ArrayList<>(List.of(ts)), new ActionResult.Done(null));
        endedAMonthAgo(asked);

        ActionTestSupport.pruneEnded(context, Duration.ofDays(30));

        assertThat(replies.forQuestion(workspace.getId(), asked.question().getId()))
                .isEmpty();
    }

    /** Nobody deleted the question: retention keeps the answer in the app, and a disconnect leaves nobody to delete it. */
    @ParameterizedTest(name = "disconnect: {0}")
    @ValueSource(booleans = {false, true})
    void shouldLeaveTheAnswerInSlackWhenItsQuestionIsErasedWithoutADelete(boolean disconnect) {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        answered(asked, slackTime(Duration.ofMinutes(1), 1));

        if (disconnect) context.getBean(SlackDataEraser.class).eraseWorkspace(workspace.getId());
        else
            redaction.removeHistory(
                    workspace.getId(), account, List.of(asked.question().getId()));

        assertThat(replies.forQuestion(workspace.getId(), asked.question().getId()))
                .as("the reply is forgotten")
                .isEmpty();
        assertThat(deletions(asked)).isEmpty();
    }

    /** Erases the question and its answer without the ledger event that a delete publishes. */
    private void erase(ConversationTurnService.Submission asked, Instant at) {
        jdbc.update(
                "UPDATE conversation_entry SET redacted_at=?,text='' WHERE turn_id=?",
                Timestamp.from(at),
                asked.turn().getId());
    }

    /** What the ledger event of this entry does. */
    private void forget(UUID entry) {
        transactions.executeWithoutResult(_ -> replies.forgetRedacted(workspace.getId(), List.of(entry)));
    }

    private static String slackTime(Duration ago, int micros) {
        return Instant.now().minus(ago).getEpochSecond() + ".%06d".formatted(micros);
    }

    /** Answers the question from its context, so that the answer derives from what the attempt read. */
    private void answer(ConversationTurnService.Submission asked) {
        var running = claims.claim(asked.turn());
        paths.forTurn(workspace.getId(), running.getId(), ZoneOffset.UTC);
        end(running, "An answer");
    }

    /** Posts the answer to the question in Slack at {@code ts}. */
    private String answered(ConversationTurnService.Submission asked, String ts) {
        answer(asked);
        posts(ts);
        attempt(asked);
        assertThat(replies.delivery(workspace.getId(), key(asked)))
                .isEqualTo(ConversationEntry.SlackDelivery.DELIVERED);
        return ts;
    }

    private String locator(ConversationTurnService.Submission asked, String ts) {
        return "slack:T1/D9/" + ts + "?question=" + asked.question().getId();
    }

    /** The answer that the outbox takes back for this question. */
    private List<String> deletions(ConversationTurnService.Submission asked) {
        return jdbc.queryForList("""
                        SELECT 'slack:' || (payload #>> '{removal,team}') || '/' || (payload #>> '{removal,channel}') || '/'
                            || (payload #>> '{removal,ts}') || '?question=' || (payload ->> 'entryId')
                          FROM agent_action WHERE workspace_id=? AND wanted='GONE' AND idempotency_key=?
                        """, String.class, workspace.getId(), key(asked)).stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    /** The answer to the post never arrives, and the read of the DM does not tell which of two messages it is. */
    private void losesThePost(ConversationTurnService.Submission asked) {
        losesThePost(asked, () -> {});
    }

    private void losesThePost(ConversationTurnService.Submission asked, Runnable during) {
        doAnswer(admittedPost(_ -> {
                    during.run();
                    throw new SlackSendException(workspace.getId(), "D9", "transport_failure");
                }))
                .when(slack)
                .postAdmitted(anyLong(), any(), any());
        when(slack.readWorkspaceMessages(anyLong(), anyString(), any(), anyString(), any(), eq(1)))
                .thenReturn(new SlackMessageService.Matches(List.of("1.1", "1.2"), false));
        attempt(asked);
        attempt(asked);
        assertThat(replies.delivery(workspace.getId(), key(asked)))
                .isEqualTo(ConversationEntry.SlackDelivery.UNCERTAIN);
    }

    private void endedAMonthAgo(ConversationTurnService.Submission asked) {
        rewrite(asked, "ended_at", "ended_at-interval '31 days'");
    }

    /** Gives this question's action another value in one column. The row is new, because the table guards its changes. */
    private void rewrite(ConversationTurnService.Submission asked, String column, String value) {
        String columns = """
                id,workspace_id,kind,lane_key,idempotency_key,delivery_key,state,payload,subject_account_id,attempts,
                max_attempts,next_attempt_at,lease_epoch,readback_ref,stop_reason,created_at,updated_at,ended_at,wanted,seen
                """;
        jdbc.update(
                "WITH old AS (DELETE FROM agent_action WHERE id=? RETURNING *) INSERT INTO agent_action(" + columns
                        + ") SELECT " + columns.replace(column, value) + " FROM old",
                action(asked));
    }

    /** Runs the waiting delete against a DM that holds these messages. */
    private void deleteFromSlack(List<String> inSlack, ActionResult expected) {
        when(deletion.delete(eq(workspace.getId()), anyString(), any())).thenAnswer(invocation -> {
            BooleanSupplier admitAtSend = invocation.getArgument(2);
            if (!admitAtSend.getAsBoolean()) return new SlackReplyDeletion.Outcome.Transient("not_admitted", null);
            var named = SlackReplyDeletion.MESSAGE.matcher(invocation.getArgument(1));
            assertThat(named.matches()).isTrue();
            assertThat(named.group("team") + "/" + named.group("channel")).isEqualTo("T1/D9");
            return inSlack.remove(named.group("ts"))
                    ? new SlackReplyDeletion.Outcome.Deleted()
                    : new SlackReplyDeletion.Outcome.AlreadyGone();
        });
        var lanes = jdbc.queryForList(
                "SELECT lane_key FROM agent_action WHERE workspace_id=? AND wanted='GONE' AND ended_at IS NULL",
                String.class,
                workspace.getId());
        assertThat(lanes).hasSize(1);
        lanes.forEach(lane -> assertThat(ActionTestSupport.runLane(executor, jdbc, Objects.requireNonNull(lane)))
                .contains(expected));
    }

    @Test
    void shouldEraseThePendingPayloadAndSendNothingAfterErasure() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        end(running, "Private complete answer");
        var id = action(asked);
        context.getBean(ActionPersonDataCatalog.class).eraseAccount(account);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action WHERE id=?", Long.class, id))
                .isZero();
        changed(running);
        verifyNoInteractions(slack);
    }

    /**
     * #5146: another person's erasure redacted the answer while its reply waited. The turn did not fail, so the lane
     * posts no failure, and the withdrawn reply is forgotten with the answer.
     */
    @Test
    void shouldWithdrawThePendingReplyAndPostNoFailureWhenItsAnswerIsRedacted() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        end(running, "An answer that read another person's data");
        var id = action(asked);
        redaction.redact(answers(running));

        attempt(asked);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action WHERE id=?", Long.class, id))
                .isZero();
        verifyNoInteractions(slack);
    }

    /** #5146: a reply is keyed by its question, so the redaction of its only answer forgets the delivered reply. */
    @Test
    void shouldForgetTheDeliveredReplyWhenItsAnswerIsRedacted() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        end(running, "A complete answer");
        posts();
        attempt(asked);
        assertThat(replies.delivery(workspace.getId(), key(asked)))
                .isEqualTo(ConversationEntry.SlackDelivery.DELIVERED);

        redaction.redact(answers(running));

        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(jdbc.queryForObject(
                                "SELECT count(*) FROM agent_action WHERE idempotency_key=?", Long.class, key(asked)))
                        .isZero());
    }

    /** An older redacted answer beside a live one: the reply carries the live answer, posts, and stays delivered. */
    @Test
    void shouldPostAndKeepTheReplyWhenOnlyAnOlderAnswerIsRedacted() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        completion.end(
                workspace.getId(),
                running.getId(),
                running.getAttempt(),
                Objects.requireNonNull(running.getRunId()),
                new ConversationTurnCompletion.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(
                                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Older words"),
                                ConversationLedgerFixtures.answer(
                                        ConversationLedgerFixtures.piId(), "The live answer")),
                        null,
                        null,
                        null,
                        null));
        redaction.redact(List.of(answers(running).getFirst()));
        posts();

        attempt(asked);

        verify(slack, times(1))
                .postAdmitted(
                        anyLong(),
                        argThat(post -> post.text().contains("The live answer")
                                && !post.text().contains("Older words")),
                        any());
        assertThat(replies.delivery(workspace.getId(), key(asked)))
                .isEqualTo(ConversationEntry.SlackDelivery.DELIVERED);
    }

    private List<UUID> answers(ConversationTurn turn) {
        return jdbc
                .queryForList(
                        "SELECT id FROM conversation_entry WHERE turn_id=? AND kind='ANSWER' ORDER BY seq",
                        UUID.class,
                        turn.getId())
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private UUID endWithFeedback(ConversationTurn running) {
        UUID feedback =
                ConversationFeedbackRows.claimedBy(jdbc, workspace.getId(), account, running.getId(), FEEDBACK_TEXT);
        endWithFeedback(running, feedback);
        return feedback;
    }

    private void endWithFeedback(ConversationTurn running, UUID feedback) {
        String call = "call-" + UUID.randomUUID();
        completion.end(
                workspace.getId(),
                running.getId(),
                running.getAttempt(),
                Objects.requireNonNull(running.getRunId()),
                new ConversationTurnCompletion.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(
                                ConversationLedgerFixtures.showFeedback(
                                        ConversationLedgerFixtures.piId(),
                                        "Here is what I saw.",
                                        Map.of(call, feedback),
                                        FEEDBACK_TEXT),
                                ConversationLedgerFixtures.toolResult(
                                        ConversationLedgerFixtures.piId(), call, "show_feedback", "Shown", false),
                                ConversationLedgerFixtures.answer(
                                        ConversationLedgerFixtures.piId(), "What do you think?")),
                        null,
                        null,
                        null,
                        null));
    }

    private Result readableFeedbackSupport() {
        long workspaceId = workspace.getId();
        String team = "T" + workspaceId;
        connectSlack(team, Instant.now());
        return new SlackThreadTestSupport(jdbc)
                .readableFeedbackSupport(practiceRows, workspace, team, account, FEEDBACK_TEXT);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldFailUnsentFeedbackEvenWhenItsQuestionOrSlackDestinationIsGone(boolean deleteQuestion) {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        UUID feedback = endWithFeedback(running);
        if (deleteQuestion)
            entries.deleteMessage(workspace.getId(), asked.question().getId());
        else conversations.clearSlackIdentities(workspace.getId());
        attempt(asked);
        ConversationReceipts.awaitSettled(jdbc);
        assertThat(jdbc.queryForObject("SELECT state FROM feedback WHERE id=?", String.class, feedback))
                .isEqualTo("FAILED");
        verifyNoInteractions(slack);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRefuseTheRenderedQuoteWhenWithdrawalCommitsBeforeOrDuringAdmission(boolean held) throws Exception {
        var support = readableFeedbackSupport();
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        UUID feedback =
                ConversationFeedbackRows.claimedWithReadableSupport(jdbc, support, running.getId(), FEEDBACK_TEXT);
        endWithFeedback(running, feedback);
        Runnable withdraw = () -> withdrawFeedback(feedback);
        var sent = new AtomicInteger();
        when(slack.postAdmitted(anyLong(), any(), any())).thenAnswer(invocation -> {
            SlackMessageService.Outgoing post = invocation.getArgument(1);
            assertThat(post.text()).contains(FEEDBACK_TEXT);
            if (!held) withdraw.run();
            return admittedPost(sending -> {
                        sent.incrementAndGet();
                        return new SlackMessageService.Posted("D9", "200.1");
                    })
                    .answer(invocation);
        });

        if (held) {
            var withdrawing = HeldTransaction.holdIn(transactions, jdbc, withdraw);
            var attempt = CompletableFuture.supplyAsync(() -> ActionTestSupport.runLane(executor, jdbc, key(asked)));
            withdrawing.commitAfter(
                    attempt,
                    () -> assertThat(withdrawing.blockedStatements())
                            .anySatisfy(sql -> assertThat(sql)
                                    .containsIgnoringCase("from feedback")
                                    .containsIgnoringCase("for share")));
            assertThat(attempt.get(20, TimeUnit.SECONDS)).containsInstanceOf(ActionResult.Abandoned.class);
        } else {
            assertThat(ActionTestSupport.runLane(executor, jdbc, key(asked)))
                    .containsInstanceOf(ActionResult.Abandoned.class);
        }
        verify(slack).postAdmitted(anyLong(), any(), any());
        assertThat(sent).hasValue(0);
        assertThat(jdbc.queryForObject(
                        "SELECT write_started_at IS NULL FROM agent_action WHERE id=?", Boolean.class, action(asked)))
                .isTrue();
    }

    private void withdrawFeedback(UUID feedback) {
        EarlierDecisions.withdraw(context, workspace.getId(), feedback, account);
    }

    @Test
    void shouldSendOnlyTheRestOfTheAnswerWhenTheNextClaimFollowsARefusedQuote() {
        var support = readableFeedbackSupport();
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        UUID feedback =
                ConversationFeedbackRows.claimedWithReadableSupport(jdbc, support, running.getId(), FEEDBACK_TEXT);
        endWithFeedback(running, feedback);
        var sent = new ArrayList<SlackMessageService.Outgoing>();
        var send = admittedPost(invocation -> {
            sent.add(invocation.getArgument(1));
            return new SlackMessageService.Posted("D9", "200.1");
        });
        when(slack.postAdmitted(anyLong(), any(), any()))
                .thenAnswer(invocation -> {
                    SlackMessageService.Outgoing post = invocation.getArgument(1);
                    assertThat(post.text()).contains(FEEDBACK_TEXT);
                    withdrawFeedback(feedback);
                    return send.answer(invocation);
                })
                .thenAnswer(send);

        assertThat(ActionTestSupport.runLane(executor, jdbc, key(asked)))
                .containsInstanceOf(ActionResult.Abandoned.class);
        assertThat(sent).isEmpty();
        expired(asked);
        assertThat(ActionTestSupport.runLane(executor, jdbc, key(asked))).containsInstanceOf(ActionResult.Done.class);
        ConversationReceipts.awaitSettled(jdbc);

        assertThat(sent).singleElement().satisfies(post -> {
            assertThat(mapper.writeValueAsString(post)).doesNotContain(FEEDBACK_TEXT, feedback.toString());
            assertThat(post.text()).contains("Here is what I saw.", "What do you think?");
            assertThat(post.blocks().getFirst())
                    .isInstanceOfSatisfying(
                            MarkdownBlock.class,
                            block -> assertThat(block.getText())
                                    .isEqualToNormalizingWhitespace("Here is what I saw. What do you think?"));
        });
        assertThat(replies.delivery(workspace.getId(), key(asked)))
                .isEqualTo(ConversationEntry.SlackDelivery.DELIVERED);
        assertThat(ConversationFeedbackRows.settled(jdbc, feedback)).isEqualTo("FAILED/FAILED/-");
    }

    @Test
    void shouldSettleClaimedFeedbackAsNotDeliveredWhenSlackGetsOnlyTheRestOfTheAnswer() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        UUID feedback = endWithFeedback(running);
        posts();

        changed(running);
        ConversationReceipts.awaitSettled(jdbc);

        var sent = ArgumentCaptor.forClass(SlackMessageService.Outgoing.class);
        verify(slack).postAdmitted(anyLong(), sent.capture(), any());
        var post = sent.getValue();
        assertThat(post.text()).contains("Here is what I saw.").doesNotContain(FEEDBACK_TEXT);
        assertThat(post.blocks().getFirst())
                .isInstanceOfSatisfying(
                        MarkdownBlock.class,
                        block -> assertThat(block.getText())
                                .contains("What do you think?")
                                .doesNotContain(FEEDBACK_TEXT));
        assertThat(replies.delivery(workspace.getId(), key(asked)))
                .isEqualTo(ConversationEntry.SlackDelivery.DELIVERED);
        assertThat(ConversationFeedbackRows.settled(jdbc, feedback)).isEqualTo("FAILED/FAILED/-");
    }

    @Test
    void shouldConfirmFeedbackOnlyAfterSlackReadbackConfirmsTheCompleteQuote() {
        var support = readableFeedbackSupport();
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        UUID feedback =
                ConversationFeedbackRows.claimedWithReadableSupport(jdbc, support, running.getId(), FEEDBACK_TEXT);
        endWithFeedback(running, feedback);
        when(slack.postAdmitted(anyLong(), any(), any())).thenAnswer(admittedPost(invocation -> {
            throw new SlackSendException(workspace.getId(), "D9", "transport_failure");
        }));
        changed(running);
        ConversationReceipts.awaitSettled(jdbc);
        assertThat(jdbc.queryForObject("SELECT state FROM feedback WHERE id=?", String.class, feedback))
                .isEqualTo("UNCONFIRMED");
        verify(slack)
                .postAdmitted(
                        anyLong(),
                        argThat(post -> post.blocks().getFirst() instanceof MarkdownBlock block
                                && block.getText().contains("> " + FEEDBACK_TEXT)),
                        any());
        when(slack.readWorkspaceMessages(anyLong(), eq("D9"), isNull(), anyString(), any(), eq(1)))
                .thenReturn(new SlackMessageService.Matches(List.of("200.1"), false));
        attempt(asked);
        ConversationReceipts.awaitSettled(jdbc);
        assertThat(jdbc.queryForObject("SELECT state FROM feedback WHERE id=?", String.class, feedback))
                .isEqualTo("DELIVERED");
        verify(slack, times(1)).postAdmitted(anyLong(), any(), any());
    }

    private ConversationTurnService.Submission reserveSecondPost() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        answer(asked);
        when(slack.postAdmitted(anyLong(), any(), any())).thenAnswer(admittedPost(_ -> {
            throw new SlackSendException(workspace.getId(), "D9", "transport_failure");
        }));
        when(slack.readWorkspaceMessages(anyLong(), eq("D9"), isNull(), anyString(), any(), eq(1)))
                .thenReturn(new SlackMessageService.Matches(List.of(), false));
        attempt(asked);
        attempt(asked);
        assertThat(jdbc.queryForObject(
                        "SELECT slack_retry_block FROM agent_action WHERE id=?", String.class, action(asked)))
                .isEqualTo("REPEATED");
        return asked;
    }

    private void assertListedForErasure(ConversationTurnService.Submission asked) {
        var dm = new ExternalDelivery(
                workspace.getId(), "slack:T1/D9?after=" + asked.question().getSlackTs() + "&answers=1");
        assertThat(context.getBean(PersonConversationReplies.class).answersForErasure(account, List.of()))
                .containsExactly(dm);
    }

    @Test
    void shouldListOnlyTheReceiptWhenSlackConfirmsTheFirstPost() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var ts = answered(asked, "200.1");
        ConversationReceipts.awaitSettled(jdbc);

        assertThat(context.getBean(PersonConversationReplies.class).answersForErasure(account, List.of()))
                .containsExactly(new ExternalDelivery(workspace.getId(), locator(asked, ts)));
    }

    @Test
    void shouldKeepTheSelectedReceiptWhenTheQuestionIsNoLongerStored() {
        var receipt = new ExternalDelivery(
                workspace.getId(),
                SlackReplyDeletion.locator(
                        "T1", "D9", "200.1", UUID.randomUUID().toString()));

        assertThat(context.getBean(PersonConversationReplies.class).answersForErasure(null, List.of(receipt)))
                .containsExactly(receipt);
    }

    @Test
    void shouldListTheReceiptAndTheDmWhenSlackConfirmsTheNextPost() {
        var asked = reserveSecondPost();
        posts();
        attempt(asked);
        ConversationReceipts.awaitSettled(jdbc);

        var receipt = new ExternalDelivery(workspace.getId(), locator(asked, "200.1"));
        var dm = new ExternalDelivery(
                workspace.getId(), "slack:T1/D9?after=" + asked.question().getSlackTs() + "&answers=1");
        var repliesForErasure = context.getBean(PersonConversationReplies.class);
        assertThat(repliesForErasure.answersForErasure(account, List.of())).containsExactly(receipt, dm);
        assertThat(repliesForErasure.answersForErasure(null, List.of(receipt))).containsExactly(receipt, dm);
    }

    @Test
    void shouldKeepTheDmOnTheListAfterTakingBackTheAnswerToADeletedQuestion() {
        var asked = reserveSecondPost();
        String ts = slackTime(Duration.ofMinutes(1), 1);
        posts(ts);
        attempt(asked);
        ConversationReceipts.awaitSettled(jdbc);
        entries.deleteMessage(workspace.getId(), asked.question().getId());
        deleteFromSlack(new ArrayList<>(List.of(ts)), new ActionResult.Done(null));

        assertThat(context.getBean(PersonConversationReplies.class).answersForErasure(account, List.of()))
                .containsExactlyInAnyOrder(
                        new ExternalDelivery(workspace.getId(), locator(asked, ts)),
                        new ExternalDelivery(
                                workspace.getId(),
                                "slack:T1/D9?after=" + asked.question().getSlackTs() + "&answers=1"));
    }

    @Test
    void shouldListTheFirstPostWhenSlackStopsTheClaimedRepeatBeforeItWrites() {
        var asked = reserveSecondPost();
        ActionTestSupport.due(jdbc, key(asked));
        var retry =
                ActionTestSupport.claimLane(jdbc, mapper, key(asked), context).orElseThrow();
        transactions.executeWithoutResult(_ -> context.getBean(SlackAnswerDeletions.class)
                .removed(workspace.getId(), "T1", "D9", retry.deliveryKey()));

        assertThat(jdbc.queryForObject("SELECT wanted FROM agent_action WHERE id=?", String.class, retry.id()))
                .isEqualTo("NOT_SENT");
        assertListedForErasure(asked);
    }

    @Test
    void shouldListTheFirstPostWhileTheReservedRepeatWaitsForRestore() {
        var asked = reserveSecondPost();
        var id = action(asked);
        assertThat(jdbc.update("""
                UPDATE agent_action SET restore_outcome = 'PENDING', restore_barrier_at = now(),
                    check_after = now() + interval '1 hour' WHERE id = ? AND state = 'ADMITTED'
                """, id)).isOne();
        try {
            assertListedForErasure(asked);
        } finally {
            jdbc.update("DELETE FROM agent_action WHERE id = ?", id);
        }
    }

    @Test
    void shouldListTheFirstPostInThePreviewWhileTheRepeatRuns() {
        var asked = reserveSecondPost();
        ActionTestSupport.due(jdbc, key(asked));
        var retry =
                ActionTestSupport.claimLane(jdbc, mapper, key(asked), context).orElseThrow();
        assertThat(retry.fence().beginWrite()).isTrue();

        assertListedForErasure(asked);
    }

    @Test
    void shouldListTheUnconfirmedAnswerForErasureWhileTheRepeatWaitsAndAfterItStops() {
        var asked = reserveSecondPost();
        assertListedForErasure(asked);

        doAnswer(admittedPost(_ -> {
                    throw new SlackSendException(workspace.getId(), "D9", "silent_mode_engaged");
                }))
                .when(slack)
                .postAdmitted(anyLong(), any(), any());
        attempt(asked);

        assertThat(replies.delivery(workspace.getId(), key(asked)))
                .isEqualTo(ConversationEntry.SlackDelivery.UNCERTAIN);
        assertListedForErasure(asked);
    }

    @Test
    void shouldTakeBackTheUnknownFirstPostWhenTheQuestionIsDeletedWhileTheRepeatWaits() {
        var asked = reserveSecondPost();
        var owner = spy(contentFor(slack, EgressGuards.open(), workspaceSummaries));
        executor = ActionTestSupport.withAdapter(context, owner.adapter(ActionKind.SLACK_POST));
        entries.deleteMessage(workspace.getId(), asked.question().getId());
        attempt(asked);

        verify(slack, times(1)).postAdmitted(anyLong(), any(), any());
        verify(owner)
                .ended(argThat(end ->
                        end.state() == ActionState.UNCERTAIN && end.reason() == ActionStopReason.WRITE_UNCONFIRMED));
        // The unconfirmed end reopens the same row for removal by key, with no receipt to identify the post.
        assertThat(jdbc.queryForList(
                        "SELECT state, wanted, seen FROM agent_action WHERE idempotency_key=?", key(asked)))
                .containsExactly(Map.of("state", "ADMITTED", "wanted", "GONE", "seen", "UNKNOWN"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldSettleTheFeedbackOfADeletedAnswerWhetherTheRepeatWaitsOrRuns(boolean claimed) {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        UUID feedback = endWithFeedback(running);
        ActionTestSupport.due(jdbc, key(asked));
        var first =
                ActionTestSupport.claimLane(jdbc, mapper, key(asked), context).orElseThrow();
        assertThat(first.fence().beginWrite()).isTrue();
        ActionTestSupport.record(context, first, new ActionResult.Reread(Duration.ZERO));
        var read =
                ActionTestSupport.claimLane(jdbc, mapper, key(asked), context).orElseThrow();
        ActionTestSupport.record(context, read, new ActionResult.Absent(Duration.ZERO, true));
        var retry = claimed
                ? ActionTestSupport.claimLane(jdbc, mapper, key(asked), context).orElseThrow()
                : null;

        transactions.executeWithoutResult(
                _ -> context.getBean(SlackAnswerDeletions.class).removed(workspace.getId(), "T1", "D9", null));
        if (retry != null)
            ActionTestSupport.record(context, retry, new ActionResult.Cancelled(ActionStopReason.WITHDRAWN));

        ConversationReceipts.awaitSettled(jdbc);
        assertThat(replies.delivery(workspace.getId(), key(asked)))
                .isEqualTo(ConversationEntry.SlackDelivery.UNCERTAIN);
        assertThat(jdbc.queryForObject("""
                SELECT f.state || '/' || c.chat_state || '/' || (c.chat_last_error IS NOT NULL)
                FROM feedback f JOIN feedback_copy c ON c.feedback_id=f.id AND c.workspace_id=f.workspace_id
                WHERE f.id=?
                """, String.class, feedback)).isEqualTo("UNCONFIRMED/WRITE_STARTED/true");
        assertThat(ActionTestSupport.claimLane(jdbc, mapper, key(asked), context))
                .isEmpty();
    }

    @Test
    void shouldKeepAnUnknownEffectUnconfirmedWhenSlackIsDisconnected() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        end(running, "Complete");
        when(slack.postAdmitted(anyLong(), any(), any())).thenAnswer(admittedPost(invocation -> {
            throw new SlackSendException(workspace.getId(), "D9", "transport_failure");
        }));
        changed(running);
        when(slack.isConnected(workspace.getId())).thenReturn(false);
        attempt(asked);
        assertThat(replies.delivery(workspace.getId(), key(asked)))
                .isEqualTo(ConversationEntry.SlackDelivery.UNCERTAIN);
        verify(slack, times(1)).postAdmitted(anyLong(), any(), any());
    }

    @Test
    void shouldEraseTheRetainedOutcomeAndProviderReferenceWithTheAccount() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        end(running, "Complete");
        posts();
        changed(running);
        UUID id = action(asked);
        context.getBean(ActionPersonDataCatalog.class).eraseAccount(account);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action WHERE id=?", Long.class, id))
                .isZero();
    }

    /** An erasure moves the timestamp of the note to the blank answer, which still is no real answer. */
    @ParameterizedTest(name = "failed: {0}, erased: {1}")
    @CsvSource({"true,", "false,", "false, USER", "false, ANSWER"})
    void shouldKeepTheAiDisclosureForTheFirstRealAnswerAfterAFailureOrBlankAnswer(
            boolean failed, @Nullable String erased) {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        completion.end(
                workspace.getId(),
                running.getId(),
                running.getAttempt(),
                Objects.requireNonNull(running.getRunId()),
                new ConversationTurnCompletion.Ending(
                        failed ? ConversationTurn.Status.FAILED : ConversationTurn.Status.DONE,
                        List.of(ConversationLedgerFixtures.answer(
                                ConversationLedgerFixtures.piId(), failed ? "unfinished" : "")),
                        failed ? "unavailable" : null,
                        null,
                        null,
                        null));
        posts();
        changed(running);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM conversation_entry WHERE turn_id=? AND kind='ANSWER' AND slack_ts IS NOT NULL",
                        Long.class,
                        running.getId()))
                .isZero();
        if (erased != null) {
            forget(Objects.requireNonNull(jdbc.queryForObject(
                    "UPDATE conversation_entry SET redacted_at=now(),text='' WHERE turn_id=? AND kind=? RETURNING id",
                    UUID.class,
                    running.getId(),
                    erased)));
            assertThat(lastAnswerTimestamp(running)).isEqualTo("200.1");
        }
        var next = ask(main, ConversationTurn.Surface.SLACK);
        var nextRunning = claims.claim(next.turn());
        end(nextRunning, "A complete answer");
        changed(nextRunning);
        verify(slack)
                .postAdmitted(
                        anyLong(),
                        argThat(post ->
                                post.text().contains(SlackConversationPosts.aiLabel(workspace.getDisplayName()))),
                        any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldSayThatTheFileWasNotReadOnlyWhenTheQuestionHadOne(boolean withFile) {
        var asked = ask(main, ConversationTurn.Surface.SLACK, withFile);
        assertThat(context.getBean(ConversationSituation.class)
                        .render(workspace.getId(), asked.turn().getId(), ZoneOffset.UTC)
                        .contains("a file, which you cannot read"))
                .isEqualTo(withFile);

        answered(asked, slackTime(Duration.ofMinutes(1), 1));

        verify(slack)
                .postAdmitted(
                        anyLong(),
                        argThat(post -> post.text().contains(SlackConversationPosts.FILE_NOT_READ) == withFile
                                && post.blocks().toString().contains(SlackConversationPosts.FILE_NOT_READ) == withFile),
                        any());
    }

    @Test
    void shouldRepeatTheAiDisclosureWhenTheOnlyAnswerThatHadItWasDeleted() {
        var first = ask(main, ConversationTurn.Surface.SLACK);
        answered(first, slackTime(Duration.ofMinutes(1), 1));
        entries.deleteMessage(workspace.getId(), first.question().getId());

        answered(ask(main, ConversationTurn.Surface.SLACK), slackTime(Duration.ofMinutes(1), 2));

        verify(slack, times(2))
                .postAdmitted(
                        anyLong(),
                        argThat(post ->
                                post.text().contains(SlackConversationPosts.aiLabel(workspace.getDisplayName()))),
                        any());
    }

    @Test
    void shouldHonorRateLimitBackoffAcrossRepeatedNotificationsAndPostOnlyOnceAfterIt() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        end(running, "Complete");
        when(slack.postAdmitted(anyLong(), any(), any()))
                .thenAnswer(admittedPost(invocation -> {
                    throw new SlackSendException(workspace.getId(), "D9", "ratelimited", 5000L);
                }))
                .thenAnswer(admittedPost(invocation -> new SlackMessageService.Posted("D9", "200.1")));
        changed(running);
        changed(running);
        verify(slack, times(1)).postAdmitted(anyLong(), any(), any());
        attempt(asked);
        assertThat(replies.delivery(workspace.getId(), key(asked)))
                .isEqualTo(ConversationEntry.SlackDelivery.DELIVERED);
        verify(slack, times(2)).postAdmitted(anyLong(), any(), any());
    }

    @Test
    void shouldFailClaimedFeedbackWithoutLinkingAnAnswerWhenSilentModePreventsThePost() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        UUID feedback = endWithFeedback(running);
        when(slack.postAdmitted(anyLong(), any(), any())).thenAnswer(admittedPost(invocation -> {
            throw new SlackSendException(workspace.getId(), "D9", "silent_mode_engaged");
        }));
        changed(running);
        ConversationReceipts.awaitSettled(jdbc);
        assertThat(jdbc.queryForObject("SELECT state FROM feedback WHERE id=?", String.class, feedback))
                .isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("SELECT stop_reason FROM agent_action WHERE id=?", String.class, action(asked)))
                .isEqualTo("SILENCED");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM conversation_entry WHERE turn_id=? AND kind='ANSWER' AND slack_ts IS NOT NULL",
                        Long.class,
                        running.getId()))
                .isZero();
        attempt(asked);
        verify(slack, times(1)).postAdmitted(anyLong(), any(), any());
    }

    @Test
    void shouldSendNothingToSlackWhenTheTurnWasStoppedInTheApp() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        completion.end(
                workspace.getId(),
                running.getId(),
                running.getAttempt(),
                Objects.requireNonNull(running.getRunId()),
                new ConversationTurnCompletion.Ending(
                        ConversationTurn.Status.STOPPED, List.of(), null, null, null, null));
        changed(running);
        attempt(asked);
        assertThat(replies.delivery(workspace.getId(), key(asked))).isEqualTo(ConversationEntry.SlackDelivery.FAILED);
        verifyNoInteractions(slack);
    }

    @Test
    void shouldSendNothingForQuestionsAskedInTheApp() {
        var asked = ask(main, ConversationTurn.Surface.APP);
        var running = claims.claim(asked.turn());
        end(running, "Only in app");
        changed(running);
        verifyNoInteractions(slack);
    }

    @Test
    void shouldWithholdAnAnswerOfASuspendedWorkspaceAndNotSendItAfterTheResume() {
        var asked = ask(main, ConversationTurn.Surface.SLACK);
        var running = claims.claim(asked.turn());
        end(running, "Complete");
        when(slack.postAdmitted(anyLong(), any(), any())).thenAnswer(_ -> {
            // The suspension commits after the answer was queued.
            status(WorkspaceStatus.SUSPENDED);
            throw new SlackSendException(workspace.getId(), "D9", "no_active_slack_connection");
        });
        changed(running);

        assertThat(jdbc.queryForMap("SELECT state, stop_reason FROM agent_action WHERE id = ?", action(asked)))
                .isEqualTo(Map.of("state", "CANCELLED", "stop_reason", "WORKSPACE_INACTIVE"));

        status(WorkspaceStatus.ACTIVE);
        changed(running);
        assertThat(ActionTestSupport.runLane(executor, jdbc, key(asked))).isEmpty();
        verify(slack, times(1)).postAdmitted(anyLong(), any(), any());
    }

    private void status(WorkspaceStatus status) {
        jdbc.update("UPDATE workspace SET status = ? WHERE id = ?", status.name(), workspace.getId());
    }
}
