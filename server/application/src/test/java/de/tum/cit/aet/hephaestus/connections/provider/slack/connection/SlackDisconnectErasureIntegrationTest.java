package de.tum.cit.aet.hephaestus.connections.provider.slack.connection;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataKeptException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataSweeper;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemChangedEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.inbox.FailedEventReplayService;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventConsumer;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventDispatch;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandlerResolver;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver.Reception;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver.Reception.Stored;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEventHandling;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.VerifiedEvent;
import de.tum.cit.aet.hephaestus.connections.provider.VerifiedEvent.Team;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.provider.slack.credential.SlackTokenAnswer;
import de.tum.cit.aet.hephaestus.connections.provider.slack.credential.SlackTokenAnswers;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackBasisRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.mentor.slack.SlackThreadTestSupport.BoundConversation;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.testconfig.ApiWebTestClient;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.SharedTestDoubles;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.security.GeneralSecurityException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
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
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * A Slack disconnect erases the Slack data at once, the conversation-derived practice rows included. A removal of the
 * Slack app closes the connection at once and erases the same data on its erasure date.
 */
class SlackDisconnectErasureIntegrationTest extends BaseIntegrationTest {

    private static final String TEAM = "TERASE";
    private static final String CHANNEL = "CERASE";
    private static final String TS = "1700000000.000100";

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private SlackConnectionStrategy slackStrategy;

    @Autowired
    private SlackBotTokenRevocationService botTokenRevocationService;

    @Autowired
    private SlackTokenAnswers tokenAnswers;

    @Autowired
    private MessageTeams teams;

    @Autowired
    private MessageHistory history;

    @Autowired
    private ProviderEventReceiver receiver;

    @Autowired
    private ProviderEventConsumer consumer;

    @Autowired
    private ProviderEventStore eventStore;

    @Autowired
    private ProviderEventDispatch dispatch;

    @Autowired
    private ProviderEventHandlerResolver resolver;

    @Autowired
    private FailedEventReplayService replays;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private SlackOAuthClient slackOAuthClient;

    @Autowired
    private SlackMessageService slackMessageService;

    @Autowired
    private CredentialBundleConverter credentialConverter;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private IdentityProviderRepository identityProviderRepository;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private PracticeVersionService practiceVersions;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    private ReviewPracticeRepository assignments;

    @Autowired
    private ReviewItemRepository reviewItems;

    @Autowired
    private ItemIndexService items;

    @Autowired
    private ResultRepository results;

    @Autowired
    private FeedbackRepository feedbacks;

    @Autowired
    private FeedbackBasisRepository bases;

    @Autowired
    private SlackMessageRepository messages;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ConnectionDataSweeper sweeper;

    @Autowired
    private ConnectionErasures erasures;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private SharedEventRecorder events;

    @Autowired
    private WebTestClient http;

    @Autowired
    private ApplicationContext context;

    @Value("${hephaestus.integration.slack.signing-secret}")
    private String signingSecret;

    private long workspaceId;
    private long memberId;
    private Practice practice;
    private Connection connection;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        IdentityProvider provider = identityProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> identityProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        Workspace workspace = workspaceRepository.save(WorkspaceTestFixtures.activeWorkspace("slack-disconnect-erase"));
        workspaceId = workspace.getId();
        memberId =
                SlackThreadTestSupport.accountWithIdentity(accounts, identities, provider, 300L, "slack-erase-member");
        memberships.createMembership(workspace, memberId, Membership.WorkspaceRole.ADMIN);
        practice = SlackThreadTestSupport.newPractice(practiceVersions, workspace, "disconnect-erase");
        Connection slack = new Connection(workspace.getId(), IntegrationKind.SLACK, new SlackConfig(TEAM, null, null));
        ConnectionFixtures.reachState(slack, ConnectionState.ACTIVE);
        slack.setCredentials(new BearerToken("xoxb-erase", null), credentialConverter);
        connection = connectionRepository.saveAndFlush(slack);
        when(slackOAuthClient.check(any(), any())).thenReturn(says(SlackTokenAnswer.ENDED));
    }

    @AfterEach
    void resetSlack() {
        reset(slackOAuthClient, slackMessageService);
        SharedTestDoubles.declareSlackMessaging(slackMessageService);
    }

    @Test
    void shouldEraseConversationDerivedPracticeRowsWhenAnAdminDisconnectsSlack() {
        BoundConversation conversation = seedConversation();

        ConnectionFixtures.disconnect(
                connectionLifecycle,
                erasures,
                connection,
                ConnectionLifecycle.Cause.byAccount(
                        "DISCONNECT", "ADMIN", memberId, UUID.randomUUID().toString(), null),
                slackStrategy);

        assertErased(conversation);
    }

    @Test
    void shouldEraseMentorIntakeWhenSlackDisconnectKeepsTheConnectionRow() {
        long connectionId = Objects.requireNonNull(connection.getId());
        jdbcTemplate.update("""
                INSERT INTO provider_event (
                    workspace_id, provider, subject, scope_key, delivery_key, producer, payload,
                    state, attempt, failures, lease_epoch, available_at, ended_at)
                VALUES (?, 'slack', 'slack.TERASE.DERASE.message_im', 'mentor-fixture', 'mentor-receipt',
                    'MENTOR', 'words'::bytea, 'DONE', 0, 0, 0, now(), now()),
                    (?, 'slack', 'slack.TERASE.DERASE.message_im', 'other-fixture', 'other-receipt',
                    'OTHER', ''::bytea, 'DONE', 0, 0, 0, now(), now())
                """, workspaceId, workspaceId);

        ConnectionFixtures.disconnect(
                connectionLifecycle,
                erasures,
                connection,
                ConnectionLifecycle.Cause.byAccount(
                        "DISCONNECT", "ADMIN", memberId, UUID.randomUUID().toString(), null),
                slackStrategy);

        assertThat(connectionRepository.findById(connectionId))
                .get()
                .extracting(Connection::getState)
                .isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(jdbcTemplate.queryForList(
                        "SELECT delivery_key FROM provider_event WHERE workspace_id = ? AND provider = 'slack'",
                        String.class,
                        workspaceId))
                .containsExactly("other-receipt");
    }

    private long failed(long workspace, String subject) {
        long id = StoredEventHandling.leased(eventStore, jdbcTemplate, workspace, subject);
        assertThat(eventStore.dead(id, 1, "Failure", Duration.ZERO)).isTrue();
        return id;
    }

    @Test
    void shouldEraseOnlyThisWorkspacesFailedAndHeldSlackEventsWhenAnAdminDisconnects() {
        long other = workspaceRepository
                .save(WorkspaceTestFixtures.activeWorkspace("other-slack"))
                .getId();
        String slack = "slack.TERASE.CERASE.message";
        String github = "github.acme.app.push";
        long dead = failed(workspaceId, slack);
        long held = StoredEventHandling.leased(eventStore, jdbcTemplate, workspaceId, slack);
        long otherDead = failed(other, slack);
        long otherHeld = StoredEventHandling.leased(eventStore, jdbcTemplate, other, slack);
        long githubDead = failed(workspaceId, github);
        long githubHeld = StoredEventHandling.leased(eventStore, jdbcTemplate, workspaceId, github);
        long unassigned = StoredEventHandling.leased(eventStore, jdbcTemplate, null, slack);

        disconnect(connection);

        assertThat(jdbcTemplate.queryForList(
                        "SELECT id FROM provider_event WHERE id IN (?, ?, ?, ?, ?, ?, ?)",
                        Long.class,
                        dead,
                        held,
                        otherDead,
                        otherHeld,
                        githubDead,
                        githubHeld,
                        unassigned))
                .containsExactlyInAnyOrder(otherDead, otherHeld, githubDead, githubHeld, unassigned);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRefuseALateSlackWriteWhenTheDisconnectCommitsDuringHandling(boolean namedStep) {
        long held = StoredEventHandling.leased(eventStore, jdbcTemplate, workspaceId, "slack.TERASE.CERASE.message");
        var meeting = meetings.meet(
                Tx.stopping(() -> finishMessage(held, namedStep), "SELECT payload FROM provider_event"),
                Tx.running(() -> {
                    disconnect(connection);
                    return stored().getState();
                }));

        assertThat(meeting.secondWaited()).isFalse();
        assertThat(meeting.second()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(meeting.first()).isFalse();
        assertThat(jdbcTemplate.queryForList("SELECT id FROM provider_event WHERE id = ?", Long.class, held))
                .isEmpty();
        assertThat(messages.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, TS))
                .isFalse();
    }

    private boolean finishMessage(long held, boolean namedStep) {
        assertThatThrownBy(() -> StoredEventHandling.dispatch(
                        dispatch,
                        held,
                        1,
                        Instant.now(),
                        attempt -> transactions.executeWithoutResult(status -> {
                            byte[] payload = Objects.requireNonNull(jdbcTemplate.queryForObject(
                                    "SELECT payload FROM provider_event WHERE id = ?", byte[].class, held));
                            if (namedStep && !attempt.claim("slack.message.ingest")) return;
                            new SlackThreadTestSupport(jdbcTemplate)
                                    .seedMessage(workspaceId, TEAM, CHANNEL, TS, TS, new String(payload, UTF_8));
                        })))
                .hasMessage("erased-during-processing");
        return eventStore.complete(held, 1);
    }

    @Test
    void shouldEraseTheDataWhenAnAdminDisconnectsDuringARemovalStep() {
        var conversation = seedConversation();
        assertThat(receiveRemoval("EvMeeting")).isEqualTo(new Stored(1));

        var claimed = StoredEventHandling.claim(eventStore, resolver, Duration.ofMinutes(2))
                .orElseThrow();
        var handler = resolver.dispatch(claimed.event().subject()).orElseThrow();
        var meeting = meetings.meet(
                Tx.stopping(() -> handleRemoval(claimed, handler), "INSERT INTO provider_event_step"),
                Tx.running(() -> {
                    disconnect(connection);
                    return stored().getState();
                }));

        assertThat(meeting.secondWaited()).isTrue();
        assertThat(meeting.first()).isFalse();
        assertThat(meeting.second()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(stored().getEraseAfter()).isNull();
        assertErased(conversation);
        // Both ends committed: the one of the removal step and the one of the admin.
        assertThat(facts()).containsExactly("CONNECTION_REMOVED", "CONNECTION_REMOVED", "CONNECTION_ERASED");
        assertThat(jdbcTemplate.queryForList("SELECT id FROM provider_event WHERE id = ?", Long.class, claimed.id()))
                .isEmpty();
    }

    /**
     * Tests run asynchronous listeners on the thread of the handler. After the removal commits, such a listener can write
     * while the disconnect deletes the event or after that, and the inbox refuses the write.
     */
    private boolean handleRemoval(ProviderEventStore.Claimed claimed, EventHandler handler) {
        try {
            return StoredEventHandling.dispatch(dispatch, claimed, handler);
        } catch (RuntimeException refused) {
            assertThat(refused.getMessage()).isIn("lease-row-busy", "erased-during-processing");
            return false;
        }
    }

    @Test
    void shouldHandleANewMessageButRefuseReplayWhenTheSameTeamReconnectsAfterTheErasure() {
        long dead = failed(workspaceId, "slack.TERASE.CERASE.message");
        uninstall(TEAM, "app_uninstalled", "EvRemoved");
        makeDue();
        sweeper.sweepNow();
        reconnect();
        assertThatThrownBy(() -> replays.replayWorkspace(workspaceId, dead, memberId))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        new SlackThreadTestSupport(jdbcTemplate).seedChannel(workspaceId, TEAM, CHANNEL, "ACTIVE");
        jdbcTemplate.update("""
                UPDATE slack_monitored_channel SET consent_announced_at = now(), ingest_after = to_timestamp(1699999999)
                WHERE workspace_id = ?
                """, workspaceId);
        when(slackMessageService.humanDisplayName(workspaceId, TEAM, "U1")).thenReturn(Optional.of("Ada"));
        String envelope = """
                {"type":"event_callback","team_id":"TERASE","event_id":"EvNew",
                 "event":{"type":"message","channel_type":"channel","channel":"CERASE",
                          "ts":"1700000000.000100","user":"U1","text":"new words"}}
                """;
        assertThat(receiver.receive(
                        IntegrationKind.SLACK,
                        fromSlack("slack.TERASE.CERASE.message", false),
                        "EvNew",
                        envelope.getBytes(UTF_8)))
                .isEqualTo(new Stored(1));

        assertThat(consumer.claimAndHandle()).isTrue();

        assertThat(eventState("EvNew")).isEqualTo("DONE");
        assertThat(jdbcTemplate.queryForList(
                        "SELECT author_slack_user_id || ':' || text FROM slack_message WHERE workspace_id = ?",
                        String.class,
                        workspaceId))
                .containsExactly("U1:new words");
    }

    @ParameterizedTest
    @CsvSource({"app_uninstalled, tokens_revoked", "tokens_revoked, app_uninstalled"})
    void shouldCloseAccessNowAndEraseOnTheDateForBothNoticesInAnyOrder(String first, String second) {
        BoundConversation conversation = seedConversation();

        uninstall(TEAM, first, "EvFirst");
        Instant eraseAfter = Objects.requireNonNull(stored().getEraseAfter());
        uninstall(TEAM, second, "EvSecond");

        assertRemovedWithItsData(conversation);
        assertThat(eraseAfter)
                .isCloseTo(Instant.now().plus(Duration.ofDays(7)), within(Duration.ofMinutes(5)))
                .isEqualTo(stored().getEraseAfter());
        sweeper.sweepNow();
        assertRemovedWithItsData(conversation);

        makeDue();
        sweeper.sweepNow();
        sweeper.sweepNow();

        assertErased(conversation);
        assertThat(stored().getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(stored().getEraseAfter()).isNull();
        assertThat(facts()).containsExactly("CONNECTION_REMOVED", "CONNECTION_ERASED");
        assertThat(ConnectionFixtures.problemsOf(stored())).containsExactly(ConnectionProblemType.CREDENTIAL_REFUSED);
        // Each report sends an alert. Its revision is the stored one, so the disconnect does not withdraw it.
        assertThat(events.of(
                        ConnectionProblemChangedEvent.class,
                        ConnectionProblemChangedEvent::connectionId,
                        Objects.requireNonNull(connection.getId())))
                .singleElement()
                .extracting(ConnectionProblemChangedEvent::revision)
                .isEqualTo(stored().getProblemsRevision());
    }

    @Test
    void shouldRemoveAndEraseOnlyThisWorkspacesSlackDataDuringAPause() {
        BoundConversation conversation = seedConversation();
        Workspace neighbour = workspaceRepository.save(WorkspaceTestFixtures.activeWorkspace("slack-neighbour"));
        var other = new Connection(neighbour.getId(), IntegrationKind.SLACK, new SlackConfig("TOTHER", null, null));
        ConnectionFixtures.reachState(other, ConnectionState.ACTIVE);
        other.setCredentials(new BearerToken("xoxb-other", null), credentialConverter);
        long otherId = connectionRepository.saveAndFlush(other).getId();
        new SlackThreadTestSupport(jdbcTemplate)
                .seedMessage(neighbour.getId(), "TOTHER", CHANNEL, TS, TS, "a message of the other workspace");
        long queued = StoredEventHandling.stored(eventStore, jdbcTemplate, workspaceId, "slack.TERASE.CERASE.message");
        long otherProvider = StoredEventHandling.stored(eventStore, jdbcTemplate, workspaceId, "github.acme.app.push");
        long otherQueued =
                StoredEventHandling.stored(eventStore, jdbcTemplate, neighbour.getId(), "slack.TOTHER.CERASE.message");
        // Not due, so the claims below cannot take it.
        jdbcTemplate.update(
                "UPDATE provider_event SET available_at = clock_timestamp() + interval '1 hour' WHERE id = ?",
                otherQueued);
        var paused = workspaceRepository.findById(workspaceId).orElseThrow();
        paused.suspend();
        workspaceRepository.saveAndFlush(paused);

        assertThat(receiver.receive(
                        IntegrationKind.SLACK,
                        fromSlack("slack.TERASE.CERASE.message", false),
                        "EvDuringPause",
                        "{}".getBytes(UTF_8)))
                .isEqualTo(new Stored(0));
        assertThat(receiveRemoval("EvRemoved")).isEqualTo(new Stored(1));
        assertThat(consumer.claimAndHandle()).isTrue();
        assertThat(consumer.claimAndHandle())
                .as("the pause holds every other event")
                .isFalse();

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT state FROM provider_event WHERE delivery_key = 'EvRemoved'", String.class))
                .isEqualTo("DONE");
        assertRemovedWithItsData(conversation);
        makeDue();
        sweeper.sweepNow();
        assertErased(conversation);
        assertThat(stored().getEraseAfter()).isNull();
        assertThat(jdbcTemplate.queryForList(
                        "SELECT id FROM provider_event WHERE id IN (?, ?, ?)",
                        Long.class,
                        queued,
                        otherProvider,
                        otherQueued))
                .as("only the waiting Slack message of this workspace goes with the erased data")
                .containsExactlyInAnyOrder(otherProvider, otherQueued);
        assertThat(connectionRepository.findById(otherId))
                .get()
                .extracting(Connection::getState)
                .isEqualTo(ConnectionState.ACTIVE);
        assertThat(messages.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(neighbour.getId(), CHANNEL, TS))
                .isTrue();
    }

    /** The way in of the notice, and the erasure on its date while the workspace stays suspended. */
    @Test
    void shouldStoreAndHandleTheSignedRemovalNoticeDuringAPause() throws GeneralSecurityException {
        BoundConversation conversation = seedConversation();
        long waiting = StoredEventHandling.stored(eventStore, jdbcTemplate, workspaceId, "github.acme.app.push");
        var paused = workspaceRepository.findById(workspaceId).orElseThrow();
        paused.suspend();
        workspaceRepository.saveAndFlush(paused);

        postSignedRemoval("EvSigned");

        assertThat(eventState("slack-EvSigned")).isEqualTo("QUEUED");
        assertThat(consumer.claimAndHandle()).isTrue();
        assertThat(consumer.claimAndHandle())
                .as("the pause holds every other event")
                .isFalse();
        assertThat(eventState("slack-EvSigned")).isEqualTo("DONE");
        assertThat(jdbcTemplate.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, waiting))
                .isEqualTo("QUEUED");
        assertRemovedWithItsData(conversation);
        assertThat(Objects.requireNonNull(stored().getEraseAfter()))
                .isCloseTo(Instant.now().plus(Duration.ofDays(7)), within(Duration.ofMinutes(5)));

        makeDue();
        sweeper.sweepNow();

        assertErased(conversation);
        assertThat(workspaceRepository.findById(workspaceId))
                .get()
                .extracting(Workspace::getStatus)
                .isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
    }

    @Test
    void shouldCloseAccessWithoutANoticeWhenSlackConfirmsThatARefusedTokenEnded() {
        var conversation = seedConversation();

        tokenAnswers.answered(workspaceId, "xoxb-erase", SlackTokenAnswer.ENDED);

        assertRemovedWithItsData(conversation);
        assertThat(Objects.requireNonNull(stored().getEraseAfter()))
                .isCloseTo(Instant.now().plus(Duration.ofDays(7)), within(Duration.ofMinutes(5)));
        assertThat(ConnectionFixtures.problemsOf(stored())).containsExactly(ConnectionProblemType.CREDENTIAL_REFUSED);
    }

    @Test
    void shouldKeepARestoredInstallationAfterTheRestoreHoldEndedUntilAnAdminConnectsAgain() {
        var conversation = seedConversation();
        jdbcTemplate.update("""
                INSERT INTO restore_barrier (id, held_since, lifted_at, lift_counts)
                VALUES (1, clock_timestamp() - interval '1 minute', clock_timestamp(), '{}')
                """);

        tokenAnswers.answered(workspaceId, "xoxb-erase", SlackTokenAnswer.ENDED);

        assertKept(conversation);
        assertThat(ConnectionFixtures.problemsOf(stored())).containsExactly(ConnectionProblemType.CREDENTIAL_REFUSED);

        ConnectionFixtures.end(connectionLifecycle, stored());
        reconnect();
        tokenAnswers.answered(workspaceId, "xoxb-reconnected", SlackTokenAnswer.ENDED);

        assertRemovedWithItsData(conversation);
    }

    @Test
    void shouldKeepAReconnectedInstallationWhenACallWithTheOldTokenWasRefused() {
        var conversation = seedConversation();

        tokenAnswers.answered(workspaceId, "xoxb-before-the-reconnect", SlackTokenAnswer.ENDED);

        assertKept(conversation);
        verifyNoInteractions(slackOAuthClient);
    }

    @Test
    void shouldKeepAReconnectedInstallationWhenAnOldNoticeArrives() {
        var conversation = seedConversation();
        when(slackOAuthClient.check(any(), any())).thenReturn(says(SlackTokenAnswer.ACCEPTED));

        uninstall(TEAM, "app_uninstalled", "EvLate");

        assertKept(conversation);
        assertThat(ConnectionFixtures.problemsOf(stored())).isEmpty();
        assertThat(jdbcTemplate.queryForList(
                        "SELECT event_type FROM connection_audit WHERE connection_id = ?",
                        String.class,
                        connection.getId()))
                .containsExactly("REMOVAL_NOT_CONFIRMED");
    }

    @Test
    void shouldKeepTheDataUnusedAndWithoutADateWhileSlackOnlyRefusesTheToken() {
        var conversation = seedConversation();
        when(slackOAuthClient.check(any(), any())).thenReturn(says(SlackTokenAnswer.REFUSED));

        uninstall(TEAM, "app_uninstalled", "EvRefused");
        ScheduledLocks.free(jdbcTemplate, SlackBotTokenRevocationService.class, "checkRefusedTokens");
        botTokenRevocationService.checkRefusedTokens();

        assertKept(conversation);
        assertThat(stored().getEraseAfter()).isNull();
        assertThat(ConnectionFixtures.problemsOf(stored())).containsExactly(ConnectionProblemType.CREDENTIAL_REFUSED);
        assertThat(teams.findUse(workspaceId)).isEqualTo(ConnectionFixtures.TOKEN_REFUSED);
        assertThat(teams.findActive(workspaceId)).map(MessageTeam::teamId).contains(TEAM);
        assertThat(history.removedAt(workspaceId)).isPresent();

        // Slack accepts the token again, for example because it now allows the address of the server.
        when(slackOAuthClient.check(any(), any())).thenReturn(says(SlackTokenAnswer.ACCEPTED));
        ScheduledLocks.free(jdbcTemplate, SlackBotTokenRevocationService.class, "checkRefusedTokens");
        botTokenRevocationService.checkRefusedTokens();

        assertKept(conversation);
        assertThat(ConnectionFixtures.problemsOf(stored())).isEmpty();
        assertThat(teams.findUse(workspaceId).allowed())
                .map(MessageTeam::teamId)
                .contains(TEAM);
        assertThat(history.removedAt(workspaceId)).isEmpty();
    }

    @Test
    void shouldKeepEverythingWhenSlackGivesNoClearAnswer() {
        var conversation = seedConversation();
        when(slackOAuthClient.check(any(), any())).thenThrow(new SlackOAuthException("bot_identity_unavailable"));

        assertThatThrownBy(() -> uninstall(TEAM, "app_uninstalled", "EvUnclear"))
                .isInstanceOf(SlackOAuthException.class);

        assertKept(conversation);
    }

    @Test
    void shouldAskAgainWhenAReconnectStoresANewTokenDuringTheCheck() {
        var conversation = seedConversation();
        when(slackOAuthClient.check(any(), any()))
                .thenAnswer(call -> {
                    var reconnected = stored();
                    reconnected.setCredentials(new BearerToken("xoxb-reconnected", null), credentialConverter);
                    connectionRepository.saveAndFlush(reconnected);
                    return says(SlackTokenAnswer.ENDED);
                })
                .thenReturn(says(SlackTokenAnswer.ACCEPTED));

        // The inbox tries the notice again after any transient failure, and the second check asks about the new token.
        assertThatThrownBy(() -> uninstall(TEAM, "app_uninstalled", "EvRace"))
                .isInstanceOf(TransientDataAccessException.class);
        assertKept(conversation);

        uninstall(TEAM, "app_uninstalled", "EvRace");
        verify(slackOAuthClient).check(TEAM, new BearerToken("xoxb-reconnected", null));
        assertKept(conversation);
    }

    @Test
    void shouldKeepTheReconnectedInstallationWhenTheSameUninstallIsHandledAgain() {
        assertThat(receiveRemoval("EvRepeated")).isEqualTo(new Stored(1));
        var payload = jdbcTemplate.queryForObject(
                "SELECT payload FROM provider_event WHERE delivery_key = 'EvRepeated'", byte[].class);
        assertThat(consumer.claimAndHandle()).isTrue();
        assertThat(stored().getState()).isEqualTo(ConnectionState.DISCONNECTED);
        reconnect();
        new SlackThreadTestSupport(jdbcTemplate)
                .seedMessage(workspaceId, TEAM, CHANNEL, TS, TS, "a message after the reconnect");

        // Even if Slack refuses the new token too, an event that already ended the connection cannot end it again.
        // The event is queued with its payload, as after a server that stopped before it could record the end of its
        // work.
        assertThat(receiveRemoval("EvRepeated")).isEqualTo(new Stored(0));
        jdbcTemplate.update(
                "UPDATE provider_event SET state = 'QUEUED', ended_at = NULL, available_at = clock_timestamp(), payload = ?"
                        + " WHERE delivery_key = 'EvRepeated'",
                payload);
        assertThat(consumer.claimAndHandle()).isTrue();

        assertThat(connectionRepository.findById(connection.getId()))
                .get()
                .extracting(Connection::getState)
                .isEqualTo(ConnectionState.ACTIVE);
        assertThat(messages.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, TS))
                .isTrue();
    }

    @Test
    void shouldLeaveTheWorkspaceIntactWhenAnUnknownTeamUninstalls() {
        var conversation = seedConversation();

        uninstall("TUNKNOWN", "app_uninstalled", "EvUnknown");

        assertThat(connectionRepository.findById(connection.getId()))
                .get()
                .extracting(Connection::getState)
                .isEqualTo(ConnectionState.ACTIVE);
        assertThat(feedbacks.findById(conversation.feedbackId())).isPresent();
    }

    @Test
    void shouldKeepTheDataWhenTheTeamReconnectsBeforeTheErasure() {
        long dead = failed(workspaceId, "slack.TERASE.CERASE.message");
        long held = StoredEventHandling.leased(eventStore, jdbcTemplate, workspaceId, "slack.TERASE.CERASE.message");
        var conversation = seedConversation();
        uninstall(TEAM, "app_uninstalled", "EvRemoved");

        reconnect();
        sweeper.sweepNow();

        assertKept(conversation);
        assertThat(stored().getEraseAfter()).isNull();
        assertThat(jdbcTemplate.queryForList(
                        "SELECT state FROM provider_event WHERE id IN (?, ?) AND octet_length(payload) > 0 ORDER BY id",
                        String.class,
                        dead,
                        held))
                .containsExactly("DEAD", "LEASED");
        assertThat(facts()).containsExactly("CONNECTION_REMOVED", "CONNECTION_KEPT");
    }

    @Test
    void shouldRefuseTheReconnectWhenTheErasureIsDue() {
        seedConversation();
        uninstall(TEAM, "app_uninstalled", "EvRemoved");
        makeDue();

        assertThatThrownBy(this::reconnect).isInstanceOf(ConnectionDataKeptException.class);

        assertThat(stored().getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(stored().getEraseAfter()).isNotNull();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldApplyAQueuedDeletionOrEditToTheDataThatAReconnectKeeps(boolean deleted) {
        seedConversation();
        new SlackThreadTestSupport(jdbcTemplate).seedChannel(workspaceId, TEAM, CHANNEL, "ACTIVE");
        jdbcTemplate.update(
                "UPDATE slack_monitored_channel SET consent_announced_at = now() WHERE workspace_id = ?", workspaceId);
        String change = deleted
                ? "\"subtype\":\"message_deleted\",\"deleted_ts\":\"" + TS + "\""
                : "\"subtype\":\"message_changed\",\"message\":{\"ts\":\"" + TS
                        + "\",\"user\":\"U1\",\"text\":\"the corrected words\",\"edited\":{\"ts\":\"1700000100.000100\"}}";
        assertThat(receiver.receive(
                        IntegrationKind.SLACK,
                        fromSlack("slack.TERASE.CERASE.message", false),
                        "EvChange",
                        """
                        {"type":"event_callback","team_id":"TERASE","event_id":"EvChange",
                         "event":{"type":"message","channel_type":"channel","channel":"CERASE",
                                  "event_ts":"1700000100.000100",%s}}
                        """.formatted(change).getBytes(UTF_8)))
                .isEqualTo(new Stored(1));
        uninstall(TEAM, "app_uninstalled", "EvRemoved");

        assertThat(consumer.claimAndHandle()).isTrue();
        reconnect();

        assertThat(jdbcTemplate.queryForMap(
                        "SELECT text, deleted_at IS NOT NULL AS deleted FROM slack_message"
                                + " WHERE workspace_id = ? AND slack_ts = ?",
                        workspaceId,
                        TS))
                .containsEntry("text", deleted ? null : "the corrected words")
                .containsEntry("deleted", deleted);
    }

    @Test
    void shouldStartEmptyWhenTheTeamReconnectsAfterTheErasure() {
        var conversation = seedConversation();
        uninstall(TEAM, "app_uninstalled", "EvRemoved");
        makeDue();
        sweeper.sweepNow();

        reconnect();

        assertErased(conversation);
        assertThat(stored().getState()).isEqualTo(ConnectionState.ACTIVE);
    }

    @Test
    void shouldKeepTheDataWhenAReconnectCommitsWhileThePassWaits() throws Exception {
        var conversation = seedConversation();
        uninstall(TEAM, "app_uninstalled", "EvRemoved");
        Instant date = Instant.now().plusSeconds(3);
        jdbcTemplate.update(
                "UPDATE connection SET erase_after = ? WHERE id = ?", Timestamp.from(date), connection.getId());

        // The person connects just before the date, and the date passes before that commits.
        var reconnect = HeldTransaction.holdIn(transactions, jdbcTemplate, this::reconnect);
        await().until(() -> Instant.now().isAfter(date));
        var pass = CompletableFuture.runAsync(sweeper::sweepNow);
        reconnect.commitAfter(pass, () -> assertThat(pass).isNotDone());
        pass.get(20, TimeUnit.SECONDS);

        assertKept(conversation);
        assertThat(facts()).containsExactly("CONNECTION_REMOVED", "CONNECTION_KEPT");
    }

    @Test
    void shouldEraseTheDataOfARemovedConnectionAtOnceWhenAnAdminAsksAndOnlyOnce() {
        var conversation = seedConversation();
        uninstall(TEAM, "app_uninstalled", "EvRemoved");

        disconnect(stored());
        disconnect(stored());

        assertErased(conversation);
        assertThat(stored().getEraseAfter()).isNull();
        // The second end is the admin's: it made the erasure due at once.
        assertThat(facts()).containsExactly("CONNECTION_REMOVED", "CONNECTION_REMOVED", "CONNECTION_ERASED");
    }

    @Test
    void shouldEraseAPersonAndKeepTheDateWhileTheDataOfTheOthersWaits() {
        seedConversation();
        new SlackThreadTestSupport(jdbcTemplate)
                .seedMessage(workspaceId, TEAM, CHANNEL, "1700000000.000200", TS, "a message of the member");
        jdbcTemplate.update(
                "UPDATE slack_message SET author_account_id = ?, author_slack_user_id = 'UMEMBER' WHERE slack_ts = ?",
                memberId,
                "1700000000.000200");
        uninstall(TEAM, "app_uninstalled", "EvRemoved");

        personData.eraseForAccount(memberId);

        assertThat(messages.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "1700000000.000200"))
                .isFalse();
        assertThat(messages.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, TS))
                .isTrue();
        assertThat(stored().getEraseAfter()).isNotNull();
    }

    @Test
    void shouldRollBackTheRemovalAndItsDateTogether() {
        BoundConversation conversation = seedConversation();
        transactions.executeWithoutResult(status -> {
            uninstall(TEAM, "app_uninstalled", "EvRollback");
            assertThat(stored().getEraseAfter()).isNotNull();
            status.setRollbackOnly();
        });

        assertKept(conversation);
        assertThat(facts()).isEmpty();
    }

    private static VerifiedEvent fromSlack(String subject, boolean onlyRemoves) {
        return new VerifiedEvent(subject, new Team("https://slack.com", TEAM), onlyRemoves, List.of());
    }

    /** @return how many events the receiver stored */
    private Reception receiveRemoval(String eventId) {
        return receiver.receive(
                IntegrationKind.SLACK,
                fromSlack("slack.TERASE.workspace.app_uninstalled", true),
                eventId,
                """
                {"type":"event_callback","team_id":"TERASE","event_id":"%s",
                 "event":{"type":"app_uninstalled"}}
                """.formatted(eventId).getBytes(UTF_8));
    }

    /** Sends the removal notice as Slack does. */
    private void postSignedRemoval(String eventId) throws GeneralSecurityException {
        String body = """
                {"type":"event_callback","team_id":"TERASE","event_id":"%s","event":{"type":"app_uninstalled"}}
                """.formatted(eventId);
        String time = Long.toString(Instant.now().getEpochSecond());
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(signingSecret.getBytes(UTF_8), "HmacSHA256"));
        String signature = HexFormat.of().formatHex(mac.doFinal(("v0:" + time + ":" + body).getBytes(UTF_8)));
        http.post()
                .uri(ApiWebTestClient.root(context, "/webhooks/slack"))
                .header("X-Slack-Request-Timestamp", time)
                .header("X-Slack-Signature", "v0=" + signature)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body.getBytes(UTF_8))
                .exchange()
                .expectStatus()
                .isAccepted()
                .expectBody(Void.class);
    }

    private @Nullable String eventState(String deliveryKey) {
        return jdbcTemplate.queryForObject(
                "SELECT state FROM provider_event WHERE workspace_id = ? AND delivery_key = ?",
                String.class,
                workspaceId,
                deliveryKey);
    }

    /** The consumer runs each event in the scope of its workspace. */
    private void uninstall(String team, String eventType, String eventId) {
        botTokenRevocationService.onUninstall(
                new Event("slack", "removal", workspaceId, Instant.EPOCH, "", null),
                team,
                eventType,
                eventId,
                EventSteps.untracked());
    }

    private Connection stored() {
        return connectionRepository.findById(connection.getId()).orElseThrow();
    }

    private void reconnect() {
        ConnectionFixtures.connect(connectionLifecycle, stored());
        var reconnected = stored();
        reconnected.setCredentials(new BearerToken("xoxb-reconnected", null), credentialConverter);
        connectionRepository.saveAndFlush(reconnected);
    }

    private void disconnect(Connection target) {
        ConnectionFixtures.disconnect(
                connectionLifecycle,
                erasures,
                target,
                ConnectionLifecycle.Cause.byAccount(
                        "DISCONNECT", "ADMIN", memberId, UUID.randomUUID().toString(), null),
                slackStrategy);
    }

    private void makeDue() {
        assertThat(jdbcTemplate.update(
                        "UPDATE connection SET erase_after = now() - interval '1 minute' WHERE id = ?",
                        connection.getId()))
                .isOne();
    }

    /** The facts about this connection, in the order of their commits. */
    private List<@Nullable String> facts() {
        return jdbcTemplate.queryForList(
                "SELECT kind FROM privacy_journal WHERE refs ->> 'connectionId' = ? ORDER BY id",
                String.class,
                Long.toString(connection.getId()));
    }

    private static SlackOAuthClient.TokenCheck says(SlackTokenAnswer answer) {
        return new SlackOAuthClient.TokenCheck(answer, null);
    }

    private void assertRemovedWithItsData(BoundConversation conversation) {
        assertThat(stored().getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(stored().hasCredentials()).isFalse();
        assertThat(stored().getEraseAfter()).isNotNull();
        assertStored(conversation);
    }

    private void assertKept(BoundConversation conversation) {
        assertThat(stored().getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(stored().hasCredentials()).isTrue();
        assertStored(conversation);
    }

    private void assertStored(BoundConversation conversation) {
        assertThat(results.findById(conversation.resultId())).isPresent();
        assertThat(feedbacks.findById(conversation.feedbackId())).isPresent();
        assertThat(messages.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, TS))
                .isTrue();
    }

    private BoundConversation seedConversation() {
        var seed = new SlackThreadTestSupport(jdbcTemplate);
        seed.seedMessage(workspaceId, TEAM, CHANNEL, TS, TS, "a message in the thread");
        seed.seedThread(workspaceId, CHANNEL, TS, TS, 1, "{" + memberId + "}");
        Long threadId = jdbcTemplate.queryForObject(
                "SELECT id FROM slack_thread WHERE workspace_id = ? AND slack_channel_id = ?",
                Long.class,
                workspaceId,
                CHANNEL);
        assertNotNull(threadId);
        BoundConversation conversation = SlackThreadTestSupport.seedBoundConversation(
                reviews,
                assignments,
                reviewItems,
                items,
                results,
                feedbacks,
                bases,
                workspaceId,
                practice,
                threadId,
                memberId);
        assertThat(results.findById(conversation.resultId())).isPresent();
        assertThat(feedbacks.findById(conversation.feedbackId())).isPresent();
        return conversation;
    }

    private void assertErased(BoundConversation conversation) {
        // Bulk erasure does not evict managed objects. Check the rows inside the transaction too.
        assertThat(results.existsById(conversation.resultId())).isFalse();
        assertThat(feedbacks.existsById(conversation.feedbackId())).isFalse();
        assertThat(messages.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, TS))
                .isFalse();
    }
}
