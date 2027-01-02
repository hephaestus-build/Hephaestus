package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionDataKeptException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionDataSweeper;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemChangedEvent;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent.Team;
import de.tum.cit.aet.hephaestus.context.integrations.slack.commands.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.context.integrations.slack.commands.SlackThreadTestSupport.ThreadCheck;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.credential.SlackTokenAnswer;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.credential.SlackTokenAnswers;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.sync.inbox.FailedEventReplayService;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventConsumer;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventDispatch;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventHandlerResolver;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventReceiver;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventReceiver.Reception;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventReceiver.Reception.Stored;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.context.sync.inbox.StoredEventHandling;
import de.tum.cit.aet.hephaestus.learning.practice.Practice;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.StoredChecks;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.testconfig.ApiWebTestClient;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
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
    private CheckRepository checks;

    @Autowired
    private FeedbackResponseRepository responses;

    @Autowired
    private StoredChecks stored;

    @Autowired
    private SlackMessageRepository messages;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbcTemplate;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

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

    @Autowired
    private SystemSecrets signingKeys;

    private static final String signingSecret = "test-signing-key";
    private WorkFixtures.SlackApp app;

    private long workspaceId;
    private long memberId;
    private Practice practice;
    private Connection connection;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        // The webhook address selects the organization. The claimers select it before dispatch,
        // which resolves the workspace from the stored event.
        receiver = fixtureSql.asCaller(receiver);
        consumer = fixtureSql.asCaller(consumer);
        eventStore = fixtureSql.asCaller(eventStore);
        dispatch = fixtureSql.asCaller(dispatch);
        // Direct calls stand in for the admin request, a pass of the sweeper or a read of fixture rows.
        workspaceRepository = fixtureSql.asCaller(workspaceRepository);
        connectionRepository = fixtureSql.asCaller(connectionRepository);
        connectionLifecycle = fixtureSql.asCaller(connectionLifecycle);
        erasures = fixtureSql.asCaller(erasures);
        sweeper = fixtureSql.asCaller(sweeper);
        replays = fixtureSql.asCaller(replays);
        teams = fixtureSql.asCaller(teams);
        history = fixtureSql.asCaller(history);
        checks = fixtureSql.asCaller(checks);
        responses = fixtureSql.asCaller(responses);
        messages = fixtureSql.asCaller(messages);

        IdentityProvider provider = identityProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> identityProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        Workspace workspace = workspaceRepository.save(WorkspaceTestFixtures.activeWorkspace("slack-disconnect-erase"));
        workspaceId = workspace.getId();
        memberId =
                SlackThreadTestSupport.accountWithIdentity(accounts, identities, provider, 300L, "slack-erase-member");
        memberships.createMembership(workspace, memberId, Membership.WorkspaceRole.ADMIN);
        Connection slack =
                ConnectionFixtures.slack(workspace.getId(), new SlackConfig(TEAM, "UBOT", null, "Slack", null));
        app = WorkFixtures.slackApp(workspace.getId());
        app.signWith(signingKeys, signingSecret);
        ConnectionFixtures.reachState(slack, ConnectionState.ACTIVE);
        slack.setCredentials(new BearerToken("xoxb-erase", null), credentialConverter);
        connection = connectionRepository.saveAndFlush(slack);
        practice = SlackThreadTestSupport.newPractice(practiceVersions, workspace, "disconnect-erase");
        when(slackOAuthClient.check(any(), any())).thenReturn(says(SlackTokenAnswer.ENDED));
    }

    @AfterEach
    void resetSlack() {
        reset(slackOAuthClient, slackMessageService);
    }

    @Test
    void shouldEraseConversationDerivedPracticeRowsWhenAnAdminDisconnectsSlack() {
        ThreadCheck conversation = seedConversation();

        ConnectionFixtures.disconnect(
                connectionLifecycle,
                erasures,
                connection,
                ConnectionLifecycle.Cause.byAccount(
                        "DISCONNECT", "ADMIN", memberId, UUID.randomUUID().toString(), null),
                slackStrategy);

        assertErased(conversation);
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

        assertThat(fixtureRows.queryForList(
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
        assertThat(fixtureRows.queryForList("SELECT id FROM provider_event WHERE id = ?", Long.class, held))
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
                            byte[] payload = Objects.requireNonNull(fixtureRows.queryForObject(
                                    "SELECT payload FROM provider_event WHERE id = ?", byte[].class, held));
                            if (namedStep && !attempt.claim("slack.message.ingest")) return;
                            new SlackThreadTestSupport(fixtureRows)
                                    .seedMessage(workspaceId, TEAM, CHANNEL, TS, TS, new String(payload, UTF_8));
                        })))
                .hasMessage("erased-during-processing");
        return eventStore.complete(held, 1);
    }

    @UnboundEntryPoint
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
        assertThat(fixtureRows.queryForList("SELECT id FROM provider_event WHERE id = ?", Long.class, claimed.id()))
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

    @UnboundEntryPoint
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
        new SlackThreadTestSupport(fixtureRows, connection.getId()).seedChannel(workspaceId, TEAM, CHANNEL, "ACTIVE");
        fixtureRows.update("""
                UPDATE slack.channel SET consent_announced_at = now(), ingest_after = to_timestamp(1699999999)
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
        assertThat(fixtureRows.queryForList(
                        "SELECT author_slack_user_id || ':' || text FROM slack.message WHERE workspace_id = ?",
                        String.class,
                        workspaceId))
                .containsExactly("U1:new words");
    }

    @ParameterizedTest
    @CsvSource({"app_uninstalled, tokens_revoked", "tokens_revoked, app_uninstalled"})
    void shouldCloseAccessNowAndEraseOnTheDateForBothNoticesInAnyOrder(String first, String second) {
        ThreadCheck conversation = seedConversation();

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

    @UnboundEntryPoint
    @Test
    void shouldRemoveAndEraseOnlyThisWorkspacesSlackDataDuringAPause() {
        ThreadCheck conversation = seedConversation();
        Workspace neighbour = workspaceRepository.save(WorkspaceTestFixtures.activeWorkspace("slack-neighbour"));
        var other = ConnectionFixtures.slack(neighbour.getId(), new SlackConfig("TOTHER", null, null));
        ConnectionFixtures.reachState(other, ConnectionState.ACTIVE);
        other.setCredentials(new BearerToken("xoxb-other", null), credentialConverter);
        long otherId = connectionRepository.saveAndFlush(other).getId();
        new SlackThreadTestSupport(fixtureRows)
                .seedMessage(neighbour.getId(), "TOTHER", CHANNEL, TS, TS, "a message of the other workspace");
        long queued = StoredEventHandling.stored(eventStore, jdbcTemplate, workspaceId, "slack.TERASE.CERASE.message");
        long otherProvider = StoredEventHandling.stored(eventStore, jdbcTemplate, workspaceId, "github.acme.app.push");
        long otherQueued =
                StoredEventHandling.stored(eventStore, jdbcTemplate, neighbour.getId(), "slack.TOTHER.CERASE.message");
        // Not due, so the claims below cannot take it.
        fixtureRows.update(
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

        assertThat(fixtureRows.queryForObject(
                        "SELECT state FROM provider_event WHERE delivery_key = 'EvRemoved'", String.class))
                .isEqualTo("DONE");
        assertRemovedWithItsData(conversation);
        makeDue();
        sweeper.sweepNow();
        assertErased(conversation);
        assertThat(stored().getEraseAfter()).isNull();
        assertThat(fixtureRows.queryForList(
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
    @UnboundEntryPoint
    @Test
    void shouldStoreAndHandleTheSignedRemovalNoticeDuringAPause() throws GeneralSecurityException {
        ThreadCheck conversation = seedConversation();
        long waiting = StoredEventHandling.stored(eventStore, jdbcTemplate, workspaceId, "github.acme.app.push");
        var paused = workspaceRepository.findById(workspaceId).orElseThrow();
        paused.suspend();
        workspaceRepository.saveAndFlush(paused);

        postSignedRemoval("EvSigned");

        assertThat(eventState(app.id() + ":slack-EvSigned")).isEqualTo("QUEUED");
        assertThat(consumer.claimAndHandle()).isTrue();
        assertThat(consumer.claimAndHandle())
                .as("the pause holds every other event")
                .isFalse();
        assertThat(eventState(app.id() + ":slack-EvSigned")).isEqualTo("DONE");
        assertThat(fixtureRows.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, waiting))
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
        fixtureRows.update("""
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
        assertThat(fixtureRows.queryForList(
                        "SELECT event_type FROM connection_audit WHERE connection_id = ?",
                        String.class,
                        connection.getId()))
                .containsExactly("REMOVAL_NOT_CONFIRMED");
    }

    @UnboundEntryPoint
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

    @UnboundEntryPoint
    @Test
    void shouldKeepTheReconnectedInstallationWhenTheSameUninstallIsHandledAgain() {
        assertThat(receiveRemoval("EvRepeated")).isEqualTo(new Stored(1));
        var payload = fixtureRows.queryForObject(
                "SELECT payload FROM provider_event WHERE delivery_key = 'EvRepeated'", byte[].class);
        assertThat(consumer.claimAndHandle()).isTrue();
        assertThat(stored().getState()).isEqualTo(ConnectionState.DISCONNECTED);
        reconnect();
        new SlackThreadTestSupport(fixtureRows)
                .seedMessage(workspaceId, TEAM, CHANNEL, TS, TS, "a message after the reconnect");

        // Even if Slack refuses the new token too, an event that already ended the connection cannot end it again.
        // The event is queued with its payload, as after a server that stopped before it could record the end of its
        // work.
        assertThat(receiveRemoval("EvRepeated")).isEqualTo(new Stored(0));
        fixtureRows.update(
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
        assertThat(responses.findById(conversation.responseId())).isPresent();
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
        assertThat(fixtureRows.queryForList(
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

    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldApplyAQueuedDeletionOrEditToTheDataThatAReconnectKeeps(boolean deleted) {
        seedConversation();
        fixtureRows.update("UPDATE slack.channel SET consent_announced_at = now() WHERE workspace_id = ?", workspaceId);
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

        assertThat(fixtureRows.queryForMap(
                        "SELECT text, deleted_at IS NOT NULL AS deleted FROM slack.message"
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
        fixtureRows.update(
                "UPDATE connection SET erase_after = ? WHERE id = ?", Timestamp.from(date), connection.getId());

        // The person connects just before the date, and the date passes before that commits.
        var reconnect = HeldTransaction.holdIn(transactions, jdbcTemplate, this::reconnect);
        await().until(() -> Instant.now().isAfter(date));
        var pass = CompletableFuture.runAsync(OrganizationJobs.capture(sweeper::sweepNow));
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
        new SlackThreadTestSupport(fixtureRows)
                .seedMessage(workspaceId, TEAM, CHANNEL, "1700000000.000200", TS, "a message of the member");
        fixtureRows.update(
                "UPDATE slack.message SET author_account_id = ?, author_slack_user_id = 'UMEMBER' WHERE slack_ts = ?",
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
        ThreadCheck conversation = seedConversation();
        transactions.executeWithoutResult(status -> {
            uninstall(TEAM, "app_uninstalled", "EvRollback");
            assertThat(stored().getEraseAfter()).isNotNull();
            status.setRollbackOnly();
        });

        assertKept(conversation);
        assertThat(facts()).isEmpty();
    }

    private VerifiedEvent fromSlack(String subject, boolean onlyRemoves) {
        return new VerifiedEvent(subject, new Team("https://slack.com", TEAM, app.id()), onlyRemoves, List.of());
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
                {"api_app_id":"%s","type":"event_callback","team_id":"TERASE","event_id":"%s","event":{"type":"app_uninstalled"}}
                """.formatted(app.nativeId(), eventId);
        String time = Long.toString(Instant.now().getEpochSecond());
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(signingSecret.getBytes(UTF_8), "HmacSHA256"));
        String signature = HexFormat.of().formatHex(mac.doFinal(("v0:" + time + ":" + body).getBytes(UTF_8)));
        http.post()
                .uri(ApiWebTestClient.root(context, app.path()))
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
        return fixtureRows.queryForObject(
                "SELECT state FROM provider_event WHERE workspace_id = ? AND delivery_key = ?",
                String.class,
                workspaceId,
                deliveryKey);
    }

    /** The consumer runs each event in the scope of its workspace. */
    private void uninstall(String team, String eventType, String eventId) {
        fixtureSql
                .first()
                .bind()
                .run(() -> OrganizationJobs.workspace(workspaceId)
                        .run(() -> botTokenRevocationService.onUninstall(
                                new Event("slack", "removal", workspaceId, Instant.EPOCH, "", null, null),
                                team,
                                eventType,
                                eventId,
                                EventSteps.untracked())));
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
        assertThat(fixtureRows.update(
                        "UPDATE connection SET erase_after = now() - interval '1 minute' WHERE id = ?",
                        connection.getId()))
                .isOne();
    }

    /** The facts about this connection, in the order of their commits. */
    private List<@Nullable String> facts() {
        return fixtureRows.queryForList(
                "SELECT kind FROM privacy_journal WHERE refs ->> 'connectionId' = ? ORDER BY id",
                String.class,
                Long.toString(connection.getId()));
    }

    private static SlackOAuthClient.TokenCheck says(SlackTokenAnswer answer) {
        return new SlackOAuthClient.TokenCheck(answer, null);
    }

    private void assertRemovedWithItsData(ThreadCheck conversation) {
        assertThat(stored().getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(stored().hasCredentials()).isFalse();
        assertThat(stored().getEraseAfter()).isNotNull();
        assertStored(conversation);
    }

    private void assertKept(ThreadCheck conversation) {
        assertThat(stored().getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(stored().hasCredentials()).isTrue();
        assertStored(conversation);
    }

    private void assertStored(ThreadCheck conversation) {
        assertThat(checks.findById(conversation.checkId())).isPresent();
        assertThat(responses.findById(conversation.responseId())).isPresent();
        assertThat(messages.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, TS))
                .isTrue();
    }

    private ThreadCheck seedConversation() {
        var seed = new SlackThreadTestSupport(fixtureRows, connection.getId());
        seed.seedChannel(workspaceId, TEAM, CHANNEL, "ACTIVE");
        seed.seedMessage(workspaceId, TEAM, CHANNEL, TS, TS, "a message in the thread");
        var item = seed.seedThread(workspaceId, CHANNEL, TS, TS, 1, "{" + memberId + "}");
        ThreadCheck conversation = fixtureSql
                .first()
                .bind()
                .call(() -> SlackThreadTestSupport.seedThreadCheck(
                        reviews, assignments, reviewItems, fixtureRows, item, stored, workspaceId, practice, memberId));
        assertThat(checks.findById(conversation.checkId())).isPresent();
        assertThat(responses.findById(conversation.responseId())).isPresent();
        return conversation;
    }

    private void assertErased(ThreadCheck conversation) {
        // Bulk erasure does not evict managed objects. Check the rows inside the transaction too.
        assertThat(checks.existsById(conversation.checkId())).isFalse();
        assertThat(responses.existsById(conversation.responseId())).isFalse();
        assertThat(messages.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, TS))
                .isFalse();
        // The thread is gone, and its item ended with it.
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM slack.thread WHERE workspace_id=?", Long.class, workspaceId))
                .isZero();
        assertThat(fixtureRows.queryForList(
                        "SELECT removed_at IS NOT NULL FROM item WHERE workspace_id=? AND kind='slack.thread'",
                        Boolean.class,
                        workspaceId))
                .containsExactly(true);
    }
}
