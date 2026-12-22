package de.tum.cit.aet.hephaestus.mentor.slack.connect;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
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
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.consumer.ProviderEventConsumer;
import de.tum.cit.aet.hephaestus.connections.consumer.ProviderEventStore;
import de.tum.cit.aet.hephaestus.connections.consumer.StoredEventHandling;
import de.tum.cit.aet.hephaestus.connections.events.IntegrationAttentionChangedEvent;
import de.tum.cit.aet.hephaestus.connections.events.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.handler.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.slack.SlackRemoval;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.webhook.ProviderEventReceiver;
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
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.handler.IntegrationDispatchScope;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** A Slack disconnect and a Slack app uninstall erase the same data, the conversation-derived practice rows included. */
class SlackDisconnectErasureIntegrationTest extends BaseIntegrationTest {

    private static final String TEAM = "TERASE";
    private static final String CHANNEL = "CERASE";
    private static final String TS = "1700000000.000100";

    @Autowired
    private ConnectionService connectionService;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private SlackConnectionStrategy slackStrategy;

    @Autowired
    private SlackRemoval uninstallService;

    @Autowired
    private ProviderEventReceiver receiver;

    @Autowired
    private ProviderEventConsumer consumer;

    @Autowired
    private ProviderEventStore eventStore;

    @Autowired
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
    private SharedEventRecorder events;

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
        Connection slack = new Connection(
                workspace, IntegrationKind.SLACK, TEAM, new ConnectionConfig.SlackConfig(TEAM, null, null, Set.of()));
        ConnectionFixtures.reachState(slack, IntegrationState.ACTIVE);
        slack.setCredentials(new BearerToken("xoxb-erase", null), credentialConverter);
        connection = connectionRepository.saveAndFlush(slack);
        when(slackOAuthClient.isRevoked(any(), any())).thenReturn(true);
    }

    @AfterEach
    void resetSlack() {
        reset(slackOAuthClient);
    }

    @Test
    void shouldEraseConversationDerivedPracticeRowsWhenAnAdminDisconnectsSlack() {
        BoundConversation conversation = seedConversation();

        connectionService.disconnect(
                connection,
                ConnectionService.TransitionRequest.byAccount(
                        IntegrationState.UNINSTALLED,
                        "DISCONNECT",
                        "ADMIN",
                        memberId,
                        UUID.randomUUID().toString(),
                        null),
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
                VALUES (?, 'slack', 'slack.TERASE.DERASE.message_im', 'mentor-fixture', 'mentor-receipt',
                    jsonb_build_object(CAST(? AS text), 'MENTOR'), ''::bytea, 'DONE', 0, 0, 0, now(), now())
                """, workspaceId, ProviderEvent.PRODUCER);

        connectionService.disconnect(
                connection,
                ConnectionService.TransitionRequest.byAccount(
                        IntegrationState.UNINSTALLED,
                        "DISCONNECT",
                        "ADMIN",
                        memberId,
                        UUID.randomUUID().toString(),
                        null),
                slackStrategy);

        assertThat(connectionRepository.findById(connectionId))
                .get()
                .extracting(Connection::getState)
                .isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE workspace_id = ? AND delivery_key = 'mentor-receipt'",
                        Long.class,
                        workspaceId))
                .isZero();
    }

    @ParameterizedTest
    @CsvSource({"app_uninstalled, tokens_revoked", "tokens_revoked, app_uninstalled"})
    void shouldEraseTheSameRowsAndReportOnceForBothNoticesInAnyOrder(String first, String second) {
        BoundConversation conversation = seedConversation();

        uninstall(TEAM, first, "EvFirst");
        uninstall(TEAM, second, "EvSecond");

        assertErased(conversation);
        assertThat(stored().getState()).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(stored().getAttentionProblem()).isEqualTo(Problem.CREDENTIAL_REVOKED);
        // Each report sends an alert. Its revision is the stored one, so the disconnect does not withdraw it.
        assertThat(events.of(
                        IntegrationAttentionChangedEvent.class,
                        IntegrationAttentionChangedEvent::connectionId,
                        Objects.requireNonNull(connection.getId())))
                .singleElement()
                .extracting(IntegrationAttentionChangedEvent::revision)
                .isEqualTo(stored().getAttentionRevision());
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationState.class,
            names = {"ACTIVE", "SUSPENDED"})
    void shouldEraseOnlyThisWorkspacesSlackDataWhenTheAppIsRemovedDuringAPause(IntegrationState state) {
        BoundConversation conversation = seedConversation();
        Workspace neighbour = workspaceRepository.save(WorkspaceTestFixtures.activeWorkspace("slack-neighbour"));
        var other = new Connection(
                neighbour,
                IntegrationKind.SLACK,
                "TOTHER",
                new ConnectionConfig.SlackConfig("TOTHER", null, null, Set.of()));
        ConnectionFixtures.reachState(other, IntegrationState.ACTIVE);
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
        if (state == IntegrationState.SUSPENDED) {
            var suspended = stored();
            ConnectionFixtures.reachState(suspended, state);
            connectionRepository.saveAndFlush(suspended);
        }
        var paused = workspaceRepository.findById(workspaceId).orElseThrow();
        paused.suspend();
        workspaceRepository.saveAndFlush(paused);

        assertThat(receiver.receive(
                        IntegrationKind.SLACK,
                        "slack.TERASE.CERASE.message",
                        "EvDuringPause",
                        Map.of(),
                        "{}".getBytes(UTF_8)))
                .isZero();
        assertThat(receiver.receive(
                        IntegrationKind.SLACK,
                        "slack.TERASE.workspace.app_uninstalled",
                        "EvRemoved",
                        Map.of(),
                        """
                        {"type":"event_callback","team_id":"TERASE","event_id":"EvRemoved",
                         "event":{"type":"app_uninstalled"}}
                        """.getBytes(UTF_8)))
                .isOne();
        assertThat(consumer.claimAndHandle()).isTrue();
        assertThat(consumer.claimAndHandle())
                .as("the pause holds every other event")
                .isFalse();

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT state FROM provider_event WHERE delivery_key = 'EvRemoved'", String.class))
                .isEqualTo("DONE");
        assertErased(conversation);
        assertThat(stored().getState()).isEqualTo(IntegrationState.UNINSTALLED);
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
                .isEqualTo(IntegrationState.ACTIVE);
        assertThat(messages.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(neighbour.getId(), CHANNEL, TS))
                .isTrue();
    }

    @Test
    void shouldCheckAndEraseEachWorkspaceOfTheTeamOnItsOwnWhenNoneIsActive() {
        BoundConversation conversation = seedConversation();
        var suspended = stored();
        ConnectionFixtures.reachState(suspended, IntegrationState.SUSPENDED);
        connectionRepository.saveAndFlush(suspended);
        Workspace second = workspaceRepository.save(WorkspaceTestFixtures.activeWorkspace("slack-second"));
        var secondToken = new BearerToken("xoxb-second", null);
        var other = new Connection(
                second, IntegrationKind.SLACK, TEAM, new ConnectionConfig.SlackConfig(TEAM, null, null, Set.of()));
        ConnectionFixtures.reachState(other, IntegrationState.SUSPENDED);
        other.setCredentials(secondToken, credentialConverter);
        long otherId = connectionRepository.saveAndFlush(other).getId();
        new SlackThreadTestSupport(jdbcTemplate)
                .seedMessage(second.getId(), TEAM, CHANNEL, TS, TS, "a message of the second workspace");
        doThrow(new SlackOAuthException("invalid_auth"))
                .doReturn(true)
                .when(slackOAuthClient)
                .isRevoked(any(), eq(secondToken));

        assertThat(receiver.receive(
                        IntegrationKind.SLACK,
                        "slack.TERASE.workspace.app_uninstalled",
                        "EvTeam",
                        Map.of(),
                        """
                        {"type":"event_callback","team_id":"TERASE","event_id":"EvTeam",
                         "event":{"type":"app_uninstalled"}}
                        """.getBytes(UTF_8)))
                .isEqualTo(2);
        assertThat(consumer.claimAndHandle()).isTrue();
        assertThat(consumer.claimAndHandle()).isTrue();

        assertErased(conversation);
        assertThat(stored().getState()).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(connectionRepository.findById(otherId))
                .get()
                .extracting(Connection::getState)
                .isEqualTo(IntegrationState.SUSPENDED);
        assertThat(messages.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(second.getId(), CHANNEL, TS))
                .isTrue();

        // Only the second workspace's row is left, so its retry cannot depend on the first erasure.
        assertThat(jdbcTemplate.update(
                        "UPDATE provider_event SET available_at = clock_timestamp() WHERE workspace_id = ? AND state = 'QUEUED'",
                        second.getId()))
                .isOne();
        assertThat(consumer.claimAndHandle()).isTrue();
        assertThat(connectionRepository.findById(otherId))
                .get()
                .extracting(Connection::getState)
                .isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(messages.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(second.getId(), CHANNEL, TS))
                .isFalse();
    }

    @Test
    void shouldEraseWithoutANoticeWhenSlackConfirmsThatARefusedTokenEnded() {
        var conversation = seedConversation();

        uninstallService.onEndedToken(workspaceId, new BearerToken("xoxb-erase", null));

        assertErased(conversation);
        assertThat(stored().getState()).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(stored().getAttentionProblem()).isEqualTo(Problem.CREDENTIAL_REVOKED);
    }

    @Test
    void shouldKeepARestoredInstallationAfterTheRestoreHoldEndedUntilAnAdminConnectsAgain() {
        var conversation = seedConversation();
        jdbcTemplate.update(
                "INSERT INTO restore_barrier (id, held_since, lifted_at) VALUES (1, clock_timestamp() - interval '1 minute', clock_timestamp())");

        uninstallService.onEndedToken(workspaceId, new BearerToken("xoxb-erase", null));

        assertKept(conversation);
        assertThat(stored().getAttentionProblem()).isEqualTo(Problem.CREDENTIAL_REVOKED);
        verifyNoInteractions(slackOAuthClient);

        // An admin who suspends and resumes the connection stores no new token.
        changeState(IntegrationState.SUSPENDED, "SUSPEND");
        changeState(IntegrationState.ACTIVE, "REACTIVATE");
        uninstallService.onEndedToken(workspaceId, new BearerToken("xoxb-erase", null));

        assertKept(conversation);
        verifyNoInteractions(slackOAuthClient);

        changeState(IntegrationState.SUSPENDED, "SUSPEND");
        changeState(IntegrationState.ACTIVE, "OAUTH_COMPLETE");
        uninstallService.onEndedToken(workspaceId, new BearerToken("xoxb-erase", null));

        assertErased(conversation);
    }

    @Test
    void shouldKeepAReconnectedInstallationWhenACallWithTheOldTokenWasRefused() {
        var conversation = seedConversation();

        uninstallService.onEndedToken(workspaceId, new BearerToken("xoxb-before-the-reconnect", null));

        assertKept(conversation);
        verifyNoInteractions(slackOAuthClient);
    }

    @Test
    void shouldKeepAReconnectedInstallationWhenAnOldNoticeArrives() {
        var conversation = seedConversation();
        when(slackOAuthClient.isRevoked(any(), any())).thenReturn(false);

        uninstall(TEAM, "app_uninstalled", "EvLate");

        assertKept(conversation);
        assertThat(stored().getAttentionProblem()).isNull();
        assertThat(jdbcTemplate.queryForList(
                        "SELECT event_type FROM connection_audit WHERE connection_id = ?",
                        String.class,
                        connection.getId()))
                .containsExactly("REMOVAL_NOT_CONFIRMED");
    }

    @Test
    void shouldKeepEverythingWhenSlackGivesNoClearAnswer() {
        var conversation = seedConversation();
        when(slackOAuthClient.isRevoked(any(), any())).thenThrow(new SlackOAuthException("invalid_auth"));

        assertThatThrownBy(() -> uninstall(TEAM, "app_uninstalled", "EvUnclear"))
                .isInstanceOf(SlackOAuthException.class);

        assertKept(conversation);
    }

    @Test
    void shouldAskAgainWhenAReconnectStoresANewTokenDuringTheCheck() {
        var conversation = seedConversation();
        when(slackOAuthClient.isRevoked(any(), any()))
                .thenAnswer(call -> {
                    var reconnected = stored();
                    reconnected.setCredentials(new BearerToken("xoxb-reconnected", null), credentialConverter);
                    connectionRepository.saveAndFlush(reconnected);
                    return true;
                })
                .thenReturn(false);

        // The inbox tries the notice again after any transient failure, and the second check asks about the new token.
        assertThatThrownBy(() -> uninstall(TEAM, "app_uninstalled", "EvRace"))
                .isInstanceOf(TransientDataAccessException.class);
        assertKept(conversation);

        uninstall(TEAM, "app_uninstalled", "EvRace");
        verify(slackOAuthClient).isRevoked(TEAM, new BearerToken("xoxb-reconnected", null));
        assertKept(conversation);
    }

    @Test
    void shouldKeepTheReconnectedInstallationWhenTheSameUninstallIsDeliveredAgain() {
        uninstall(TEAM, "app_uninstalled", "EvRepeated");
        var removed = connectionRepository.findById(connection.getId()).orElseThrow();
        assertThat(removed.getState()).isEqualTo(IntegrationState.UNINSTALLED);
        connectionService.transition(
                removed,
                ConnectionService.TransitionRequest.byAccount(
                        IntegrationState.ACTIVE, "OAUTH_COMPLETE", "USER", memberId, "oauth-reconnected", null));
        var reconnected = stored();
        reconnected.setCredentials(new BearerToken("xoxb-reconnected", null), credentialConverter);
        connectionRepository.saveAndFlush(reconnected);
        new SlackThreadTestSupport(jdbcTemplate)
                .seedMessage(workspaceId, TEAM, CHANNEL, TS, TS, "a message after the reconnect");

        // Even if Slack refuses the new token too, an event that already ended the connection cannot end it again.
        uninstall(TEAM, "app_uninstalled", "EvRepeated");

        assertThat(connectionRepository.findById(connection.getId()))
                .get()
                .extracting(Connection::getState)
                .isEqualTo(IntegrationState.ACTIVE);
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
                .isEqualTo(IntegrationState.ACTIVE);
        assertThat(feedbacks.findById(conversation.feedbackId())).isPresent();
    }

    @Test
    void shouldLeaveBothBindingsAndTheWorkspaceIntactWhenAnotherTeamIsActive() {
        var conversation = seedConversation();
        var suspended = new Connection(
                workspaceRepository.findById(workspaceId).orElseThrow(),
                IntegrationKind.SLACK,
                "TOLD",
                new ConnectionConfig.SlackConfig("TOLD", null, null, Set.of()));
        ConnectionFixtures.reachState(suspended, IntegrationState.SUSPENDED);
        suspended.setCredentials(new BearerToken("xoxb-old-team", null), credentialConverter);
        long oldId = connectionRepository.saveAndFlush(suspended).getId();

        assertThatThrownBy(() -> uninstall("TOLD", "app_uninstalled", "EvOld"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("multiple live Slack connections");
        assertThat(connectionRepository.findById(oldId))
                .get()
                .extracting(Connection::getState)
                .isEqualTo(IntegrationState.SUSPENDED);
        assertThat(connectionRepository.findById(connection.getId()))
                .get()
                .extracting(Connection::getState)
                .isEqualTo(IntegrationState.ACTIVE);
        assertThat(feedbacks.findById(conversation.feedbackId())).isPresent();
        assertThat(messages.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, TS))
                .isTrue();
    }

    @Test
    void shouldRollBackTheUninstallAndItsErasureTogether() {
        BoundConversation conversation = seedConversation();
        transactions.executeWithoutResult(status -> {
            uninstall(TEAM, "app_uninstalled", "EvRollback");
            assertErased(conversation);
            status.setRollbackOnly();
        });

        assertThat(connectionRepository.findById(connection.getId()))
                .get()
                .extracting(Connection::getState)
                .isEqualTo(IntegrationState.ACTIVE);
        assertThat(results.findById(conversation.resultId())).isPresent();
        assertThat(feedbacks.findById(conversation.feedbackId())).isPresent();
        assertThat(messages.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, TS))
                .isTrue();
    }

    /** The consumer runs each event in the scope of its workspace. */
    private void uninstall(String team, String eventType, String eventId) {
        new IntegrationDispatchScope(workspaceId).call(() -> {
            uninstallService.onUninstall(team, eventType, eventId);
            return null;
        });
    }

    private void changeState(IntegrationState next, String event) {
        connectionService.transition(
                stored(),
                ConnectionService.TransitionRequest.byAccount(
                        next, event, "ADMIN", memberId, UUID.randomUUID().toString(), null));
    }

    private Connection stored() {
        return connectionRepository.findById(connection.getId()).orElseThrow();
    }

    private void assertKept(BoundConversation conversation) {
        assertThat(stored().getState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(stored().hasCredentials()).isTrue();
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
