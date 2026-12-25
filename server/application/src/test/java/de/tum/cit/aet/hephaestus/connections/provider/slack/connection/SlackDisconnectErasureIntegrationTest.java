package de.tum.cit.aet.hephaestus.connections.provider.slack.connection;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.TestErasure;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataKeptException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataSweeper;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemChangedEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.OwnInbox;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver.Reception;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver.Reception.Stored;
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
import de.tum.cit.aet.hephaestus.practices.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.testconfig.ApiWebTestClient;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.OwnMock;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.resource.IntegrationDispatchScope;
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
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A Slack disconnect erases the Slack data at once, the conversation-derived practice rows included. A removal of the
 * Slack app closes the connection at once and erases the same data on its erasure date.
 */
@ResourceLock(ConnectionFixtures.DUE_ERASURES)
@ResourceLock(value = OwnInbox.SLACK_WEBHOOKS, mode = ResourceAccessMode.READ)
class SlackDisconnectErasureIntegrationTest extends BaseIntegrationTest {

    private final String team = "TERASE" + Unique.id();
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
    private ConnectionQueries connectionQueries;

    @Autowired
    private ConnectionQueries.Removed removedConnections;

    @Autowired
    private ProviderEventReceiver receiver;

    @OwnMock
    private SlackOAuthClient slackOAuthClient;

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
    private SharedEventRecorder events;

    @Autowired
    private WebTestClient http;

    @Autowired
    private ApplicationContext context;

    @Value("${hephaestus.integration.slack.signing-secret}")
    private String signingSecret;

    /** Its consumer handles the events of this test alone. */
    private OwnInbox inbox;

    private long workspaceId;
    private long memberId;
    private Practice practice;
    private Connection connection;

    @BeforeEach
    void setUp() {
        IdentityProvider provider = IdentityProviderFixtures.provider(
                identityProviderRepository, IdentityProviderType.GITHUB, "https://github.com");
        Workspace workspace =
                workspaceRepository.save(WorkspaceTestFixtures.activeWorkspace(Unique.name("slack-disconnect-erase")));
        workspaceId = workspace.getId();
        inbox = new OwnInbox(context);
        inbox.ownWorkspace(workspaceId);
        memberId = SlackThreadTestSupport.accountWithIdentity(
                accounts, identities, provider, Unique.id(), "slack-erase-member");
        memberships.createMembership(workspace, memberId, Membership.WorkspaceRole.ADMIN);
        practice = SlackThreadTestSupport.newPractice(practiceVersions, workspace, "disconnect-erase");
        Connection slack = new Connection(workspace.getId(), IntegrationKind.SLACK, new SlackConfig(team, null, null));
        ConnectionFixtures.reachState(slack, ConnectionState.ACTIVE);
        slack.setCredentials(new BearerToken("xoxb-erase", null), credentialConverter);
        connection = connectionRepository.saveAndFlush(slack);
        when(slackOAuthClient.check(eq(team), any())).thenReturn(says(SlackTokenAnswer.ENDED));
    }

    @AfterEach
    void closeInboxAndBarrier() {
        inbox.close();
        jdbcTemplate.update("DELETE FROM restore_barrier WHERE held_since = '1900-01-01'");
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
                    workspace_id, provider, subject, scope_key, delivery_key, headers, payload,
                    state, attempt, failures, lease_epoch, available_at, ended_at)
                VALUES (?, 'slack', ?, 'mentor-fixture', 'mentor-receipt',
                    jsonb_build_object(CAST(? AS text), 'MENTOR'), ''::bytea, 'DONE', 0, 0, 0, now(), now())
                """, workspaceId, "slack." + team + ".DERASE.message_im", ProviderEvent.PRODUCER);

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
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE workspace_id = ? AND delivery_key = 'mentor-receipt'",
                        Long.class,
                        workspaceId))
                .isZero();
    }

    @ParameterizedTest
    @CsvSource({"app_uninstalled, tokens_revoked", "tokens_revoked, app_uninstalled"})
    void shouldCloseAccessNowAndEraseOnTheDateForBothNoticesInAnyOrder(String first, String second) {
        BoundConversation conversation = seedConversation();

        uninstall(team, first, "EvFirst");
        Instant eraseAfter = Objects.requireNonNull(stored().getEraseAfter());
        uninstall(team, second, "EvSecond");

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
        Workspace neighbour =
                workspaceRepository.save(WorkspaceTestFixtures.activeWorkspace(Unique.name("slack-neighbour")));
        String otherTeam = "TOTHER" + Unique.id();
        inbox.ownWorkspace(neighbour.getId());
        var other = new Connection(neighbour.getId(), IntegrationKind.SLACK, new SlackConfig(otherTeam, null, null));
        ConnectionFixtures.reachState(other, ConnectionState.ACTIVE);
        other.setCredentials(new BearerToken("xoxb-other", null), credentialConverter);
        long otherId = connectionRepository.saveAndFlush(other).getId();
        new SlackThreadTestSupport(jdbcTemplate)
                .seedMessage(neighbour.getId(), otherTeam, CHANNEL, TS, TS, "a message of the other workspace");
        long queued = StoredEventHandling.stored(
                inbox.store(), jdbcTemplate, workspaceId, "slack." + team + ".CERASE.message");
        long otherProvider =
                StoredEventHandling.stored(inbox.store(), jdbcTemplate, workspaceId, "github.acme.app.push");
        long otherQueued = StoredEventHandling.stored(
                inbox.store(), jdbcTemplate, neighbour.getId(), "slack." + otherTeam + ".CERASE.message");
        // Not due, so the claims below cannot take it.
        jdbcTemplate.update(
                "UPDATE provider_event SET available_at = clock_timestamp() + interval '1 hour' WHERE id = ?",
                otherQueued);
        var paused = workspaceRepository.findById(workspaceId).orElseThrow();
        paused.suspend();
        workspaceRepository.saveAndFlush(paused);

        assertThat(receiver.receive(
                        IntegrationKind.SLACK,
                        fromSlack("slack." + team + ".CERASE.message", false),
                        "EvDuringPause",
                        "{}".getBytes(UTF_8)))
                .isEqualTo(new Stored(0));
        assertThat(receiveRemoval("EvRemoved")).isEqualTo(new Stored(1));
        assertThat(inbox.consumer().claimAndHandle()).isTrue();
        assertThat(inbox.consumer().claimAndHandle())
                .as("the pause holds every other event")
                .isFalse();

        assertThat(eventState("EvRemoved")).isEqualTo("DONE");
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
        long waiting = StoredEventHandling.stored(inbox.store(), jdbcTemplate, workspaceId, "github.acme.app.push");
        var paused = workspaceRepository.findById(workspaceId).orElseThrow();
        paused.suspend();
        workspaceRepository.saveAndFlush(paused);

        postSignedRemoval("EvSigned");

        assertThat(eventState("slack-EvSigned")).isEqualTo("QUEUED");
        assertThat(inbox.consumer().claimAndHandle()).isTrue();
        assertThat(inbox.consumer().claimAndHandle())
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
        // The hold is older than everything that a test beside this one sends, so it concerns only this connection.
        jdbcTemplate.update("UPDATE connection SET activated_at = '1899-01-01' WHERE id = ?", connection.getId());
        jdbcTemplate.update("""
                INSERT INTO restore_barrier (id, held_since, lifted_at, lift_counts)
                VALUES (1, '1900-01-01', '1900-01-02', '{}')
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
        when(slackOAuthClient.check(eq(team), any())).thenReturn(says(SlackTokenAnswer.ACCEPTED));

        uninstall(team, "app_uninstalled", "EvLate");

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
        when(slackOAuthClient.check(eq(team), any())).thenReturn(says(SlackTokenAnswer.REFUSED));

        uninstall(team, "app_uninstalled", "EvRefused");
        ScheduledLocks.free(jdbcTemplate, SlackBotTokenRevocationService.class, "checkRefusedTokens");
        botTokenRevocationService.checkRefusedTokens();

        assertKept(conversation);
        assertThat(stored().getEraseAfter()).isNull();
        assertThat(ConnectionFixtures.problemsOf(stored())).containsExactly(ConnectionProblemType.CREDENTIAL_REFUSED);
        assertThat(connectionQueries.findActiveRefs(workspaceId, IntegrationKind.SLACK))
                .isEmpty();
        assertThat(removedConnections.removedAt(workspaceId, IntegrationKind.SLACK))
                .isPresent();

        // Slack accepts the token again, for example because it now allows the address of the server.
        when(slackOAuthClient.check(eq(team), any())).thenReturn(says(SlackTokenAnswer.ACCEPTED));
        ScheduledLocks.free(jdbcTemplate, SlackBotTokenRevocationService.class, "checkRefusedTokens");
        botTokenRevocationService.checkRefusedTokens();

        assertKept(conversation);
        assertThat(ConnectionFixtures.problemsOf(stored())).isEmpty();
        assertThat(connectionQueries.findActiveRefs(workspaceId, IntegrationKind.SLACK))
                .hasSize(1);
        assertThat(removedConnections.removedAt(workspaceId, IntegrationKind.SLACK))
                .isEmpty();
    }

    @Test
    void shouldKeepEverythingWhenSlackGivesNoClearAnswer() {
        var conversation = seedConversation();
        when(slackOAuthClient.check(eq(team), any())).thenThrow(new SlackOAuthException("bot_identity_unavailable"));

        assertThatThrownBy(() -> uninstall(team, "app_uninstalled", "EvUnclear"))
                .isInstanceOf(SlackOAuthException.class);

        assertKept(conversation);
    }

    @Test
    void shouldAskAgainWhenAReconnectStoresANewTokenDuringTheCheck() {
        var conversation = seedConversation();
        when(slackOAuthClient.check(eq(team), any()))
                .thenAnswer(call -> {
                    var reconnected = stored();
                    reconnected.setCredentials(new BearerToken("xoxb-reconnected", null), credentialConverter);
                    connectionRepository.saveAndFlush(reconnected);
                    return says(SlackTokenAnswer.ENDED);
                })
                .thenReturn(says(SlackTokenAnswer.ACCEPTED));

        // The inbox tries the notice again after any transient failure, and the second check asks about the new token.
        assertThatThrownBy(() -> uninstall(team, "app_uninstalled", "EvRace"))
                .isInstanceOf(TransientDataAccessException.class);
        assertKept(conversation);

        uninstall(team, "app_uninstalled", "EvRace");
        verify(slackOAuthClient).check(team, new BearerToken("xoxb-reconnected", null));
        assertKept(conversation);
    }

    @Test
    void shouldKeepTheReconnectedInstallationWhenTheSameUninstallIsHandledAgain() {
        assertThat(receiveRemoval("EvRepeated")).isEqualTo(new Stored(1));
        var payload = jdbcTemplate.queryForObject(
                "SELECT payload FROM provider_event WHERE workspace_id = ? AND delivery_key = 'EvRepeated'",
                byte[].class,
                workspaceId);
        assertThat(inbox.consumer().claimAndHandle()).isTrue();
        assertThat(stored().getState()).isEqualTo(ConnectionState.DISCONNECTED);
        reconnect();
        new SlackThreadTestSupport(jdbcTemplate)
                .seedMessage(workspaceId, team, CHANNEL, TS, TS, "a message after the reconnect");

        // Even if Slack refuses the new token too, an event that already ended the connection cannot end it again.
        // The event is queued with its payload, as after a server that stopped before it could record the end of its
        // work.
        assertThat(receiveRemoval("EvRepeated")).isEqualTo(new Stored(0));
        jdbcTemplate.update(
                "UPDATE provider_event SET state = 'QUEUED', ended_at = NULL, available_at = clock_timestamp(), payload = ?"
                        + " WHERE workspace_id = ? AND delivery_key = 'EvRepeated'",
                payload,
                workspaceId);
        assertThat(inbox.consumer().claimAndHandle()).isTrue();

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
        var conversation = seedConversation();
        uninstall(team, "app_uninstalled", "EvRemoved");

        reconnect();
        sweeper.sweepNow();

        assertKept(conversation);
        assertThat(stored().getEraseAfter()).isNull();
        assertThat(facts()).containsExactly("CONNECTION_REMOVED", "CONNECTION_KEPT");
    }

    @Test
    void shouldRefuseTheReconnectWhenTheErasureIsDue() {
        seedConversation();
        uninstall(team, "app_uninstalled", "EvRemoved");
        makeDue();

        assertThatThrownBy(this::reconnect).isInstanceOf(ConnectionDataKeptException.class);

        assertThat(stored().getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(stored().getEraseAfter()).isNotNull();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldApplyAQueuedDeletionOrEditToTheDataThatAReconnectKeeps(boolean deleted) {
        seedConversation();
        new SlackThreadTestSupport(jdbcTemplate).seedChannel(workspaceId, team, CHANNEL, "ACTIVE");
        jdbcTemplate.update(
                "UPDATE slack_monitored_channel SET consent_announced_at = now() WHERE workspace_id = ?", workspaceId);
        String change = deleted
                ? "\"subtype\":\"message_deleted\",\"deleted_ts\":\"" + TS + "\""
                : "\"subtype\":\"message_changed\",\"message\":{\"ts\":\"" + TS
                        + "\",\"user\":\"U1\",\"text\":\"the corrected words\",\"edited\":{\"ts\":\"1700000100.000100\"}}";
        assertThat(receiver.receive(
                        IntegrationKind.SLACK,
                        fromSlack("slack." + team + ".CERASE.message", false),
                        "EvChange",
                        """
                        {"type":"event_callback","team_id":"%s","event_id":"EvChange",
                         "event":{"type":"message","channel_type":"channel","channel":"CERASE",
                                  "event_ts":"1700000100.000100",%s}}
                        """.formatted(team, change).getBytes(UTF_8)))
                .isEqualTo(new Stored(1));
        uninstall(team, "app_uninstalled", "EvRemoved");

        assertThat(inbox.consumer().claimAndHandle()).isTrue();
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
        uninstall(team, "app_uninstalled", "EvRemoved");
        makeDue();
        sweeper.sweepNow();

        reconnect();

        assertErased(conversation);
        assertThat(stored().getState()).isEqualTo(ConnectionState.ACTIVE);
    }

    @Test
    void shouldKeepTheDataWhenAReconnectCommitsWhileThePassWaits() throws Exception {
        var conversation = seedConversation();
        uninstall(team, "app_uninstalled", "EvRemoved");
        makeDue();

        // The person connected before the date, and the date passed before that commits: only the uncommitted
        // transaction still sees a date to come.
        var reconnect = HeldTransaction.holdIn(transactions, jdbcTemplate, () -> {
            jdbcTemplate.update(
                    "UPDATE connection SET erase_after = now() + interval '1 hour' WHERE id = ?", connection.getId());
            reconnect();
        });
        var pass = CompletableFuture.runAsync(sweeper::sweepNow, Thread::startVirtualThread);
        reconnect.commitAfter(pass, () -> assertThat(pass).isNotDone());
        pass.get(20, TimeUnit.SECONDS);

        assertKept(conversation);
        assertThat(facts()).containsExactly("CONNECTION_REMOVED", "CONNECTION_KEPT");
    }

    @Test
    void shouldEraseTheDataOfARemovedConnectionAtOnceWhenAnAdminAsksAndOnlyOnce() {
        var conversation = seedConversation();
        uninstall(team, "app_uninstalled", "EvRemoved");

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
                .seedMessage(workspaceId, team, CHANNEL, "1700000000.000200", TS, "a message of the member");
        jdbcTemplate.update(
                "UPDATE slack_message SET author_account_id = ?, author_slack_user_id = 'UMEMBER'"
                        + " WHERE workspace_id = ? AND slack_ts = ?",
                memberId,
                workspaceId,
                "1700000000.000200");
        uninstall(team, "app_uninstalled", "EvRemoved");

        // The conversation has a result and feedback about the member, and both hold the membership.
        var erasures = TestErasure.of(context)
                .only(TestErasure.reviewsAnd("slack_thread", "slack_message", "connection_audit"))
                .build();
        ErasureFixtures.eraseAccount(erasures, memberId);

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
            uninstall(team, "app_uninstalled", "EvRollback");
            assertThat(stored().getEraseAfter()).isNotNull();
            status.setRollbackOnly();
        });

        assertKept(conversation);
        assertThat(facts()).isEmpty();
    }

    private VerifiedEvent fromSlack(String subject, boolean onlyRemoves) {
        return new VerifiedEvent(subject, new Team("https://slack.com", team), onlyRemoves, Map.of());
    }

    /** @return how many events the receiver stored */
    private Reception receiveRemoval(String eventId) {
        return receiver.receive(
                IntegrationKind.SLACK,
                fromSlack("slack." + team + ".workspace.app_uninstalled", true),
                eventId,
                """
                {"type":"event_callback","team_id":"%s","event_id":"%s",
                 "event":{"type":"app_uninstalled"}}
                """.formatted(team, eventId).getBytes(UTF_8));
    }

    /** Sends the removal notice as Slack does. */
    private void postSignedRemoval(String eventId) throws GeneralSecurityException {
        String body = """
                {"type":"event_callback","team_id":"%s","event_id":"%s","event":{"type":"app_uninstalled"}}
                """.formatted(team, eventId);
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
        new IntegrationDispatchScope(workspaceId).call(() -> {
            botTokenRevocationService.onUninstall(team, eventType, eventId, EventAttempt.none());
            return null;
        });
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
        seed.seedMessage(workspaceId, team, CHANNEL, TS, TS, "a message in the thread");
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
