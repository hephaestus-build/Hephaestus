package de.tum.cit.aet.hephaestus.mentor.slack.connect;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttentionChangedEvent;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.api.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventConsumer;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEventHandling;
import de.tum.cit.aet.hephaestus.connections.slack.SlackRemoval;
import de.tum.cit.aet.hephaestus.connections.slack.connect.SlackConfig;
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
import de.tum.cit.aet.hephaestus.workspaces.resource.IntegrationDispatchScope;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
    private ConnectionLifecycle connectionLifecycle;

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
        Connection slack =
                new Connection(workspace.getId(), IntegrationKind.SLACK, TEAM, new SlackConfig(TEAM, null, null));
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

        connectionLifecycle.disconnect(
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
                VALUES (?, 'slack', 'slack.TERASE.DERASE.message_im', 'mentor-fixture', 'mentor-receipt',
                    jsonb_build_object(CAST(? AS text), 'MENTOR'), ''::bytea, 'DONE', 0, 0, 0, now(), now())
                """, workspaceId, ProviderEvent.PRODUCER);

        connectionLifecycle.disconnect(
                connection,
                ConnectionLifecycle.Cause.byAccount(
                        "DISCONNECT", "ADMIN", memberId, UUID.randomUUID().toString(), null),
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

    @Test
    void shouldEraseOnlyThisWorkspacesSlackDataWhenTheAppIsRemovedDuringAPause() {
        BoundConversation conversation = seedConversation();
        Workspace neighbour = workspaceRepository.save(WorkspaceTestFixtures.activeWorkspace("slack-neighbour"));
        var other = new Connection(
                neighbour.getId(), IntegrationKind.SLACK, "TOTHER", new SlackConfig("TOTHER", null, null));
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
        assertThat(receiveRemoval("EvRemoved")).isOne();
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
        jdbcTemplate.update("""
                INSERT INTO restore_barrier (id, held_since, lifted_at, lift_counts)
                VALUES (1, clock_timestamp() - interval '1 minute', clock_timestamp(), '{}')
                """);

        uninstallService.onEndedToken(workspaceId, new BearerToken("xoxb-erase", null));

        assertKept(conversation);
        assertThat(stored().getAttentionProblem()).isEqualTo(Problem.CREDENTIAL_REVOKED);
        verifyNoInteractions(slackOAuthClient);

        ConnectionFixtures.end(connectionLifecycle, stored());
        ConnectionFixtures.connect(connectionLifecycle, stored());
        var reconnected = stored();
        reconnected.setCredentials(new BearerToken("xoxb-reconnected", null), credentialConverter);
        connectionRepository.saveAndFlush(reconnected);
        uninstallService.onEndedToken(workspaceId, new BearerToken("xoxb-reconnected", null));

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
    void shouldKeepTheReconnectedInstallationWhenTheSameUninstallIsHandledAgain() {
        assertThat(receiveRemoval("EvRepeated")).isOne();
        assertThat(consumer.claimAndHandle()).isTrue();
        var removed = connectionRepository.findById(connection.getId()).orElseThrow();
        assertThat(removed.getState()).isEqualTo(IntegrationState.UNINSTALLED);
        ConnectionFixtures.connect(connectionLifecycle, removed);
        var reconnected = stored();
        reconnected.setCredentials(new BearerToken("xoxb-reconnected", null), credentialConverter);
        connectionRepository.saveAndFlush(reconnected);
        new SlackThreadTestSupport(jdbcTemplate)
                .seedMessage(workspaceId, TEAM, CHANNEL, TS, TS, "a message after the reconnect");

        // Even if Slack refuses the new token too, an event that already ended the connection cannot end it again.
        // The event is queued as after a server that stopped before it could record the end of its work.
        assertThat(receiveRemoval("EvRepeated")).isZero();
        jdbcTemplate.update(
                "UPDATE provider_event SET state = 'QUEUED', ended_at = NULL, available_at = clock_timestamp()"
                        + " WHERE delivery_key = 'EvRepeated'");
        assertThat(consumer.claimAndHandle()).isTrue();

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

    /** @return how many events the receiver stored */
    private int receiveRemoval(String eventId) {
        return receiver.receive(
                IntegrationKind.SLACK, "slack.TERASE.workspace.app_uninstalled", eventId, Map.of(), """
                {"type":"event_callback","team_id":"TERASE","event_id":"%s",
                 "event":{"type":"app_uninstalled"}}
                """.formatted(
                                eventId)
                        .getBytes(UTF_8));
    }

    /** The consumer runs each event in the scope of its workspace. */
    private void uninstall(String team, String eventType, String eventId) {
        new IntegrationDispatchScope(workspaceId).call(() -> {
            uninstallService.onUninstall(team, eventType, eventId);
            return null;
        });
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
