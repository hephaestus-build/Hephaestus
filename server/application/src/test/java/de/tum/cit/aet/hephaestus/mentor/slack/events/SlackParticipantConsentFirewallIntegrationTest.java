package de.tum.cit.aet.hephaestus.mentor.slack.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventDispatch;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEventHandling;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackStoredConnections;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextFence;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.mentor.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.mentor.slack.identity.SlackRosterIdentityResolver;
import de.tum.cit.aet.hephaestus.mentor.slack.retention.SlackDataEraser;
import de.tum.cit.aet.hephaestus.reviews.spi.ConversationFeedbackErasure;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Real-Postgres proof of the person-level ingestion firewall (the #1-defect fix). With the capability on and the
 * channel {@code ACTIVE}, an author who opted OUT of ingestion has their message dropped, while a non-opted-out
 * author on the SAME channel is stored — the composed gate is
 * {@code capability AND channel==ACTIVE AND NOT ingestionOptedOut(workspace, author)}. Then opting the person back
 * in re-allows their ingest. The assertions fail if the person firewall is removed (the opted-out author's message
 * would be stored).
 */
class SlackParticipantConsentFirewallIntegrationTest extends BaseIntegrationTest {

    private final String team = "T" + Unique.id();
    private static final String CHANNEL = "C1";
    private static final String OPTED_OUT_USER = "UOUT";
    private static final String ALLOWED_USER = "UOK";

    @Autowired
    private WorkspaceLocks workspaceLocks;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private SlackMessageRepository messageRepository;

    @Autowired
    private SlackThreadRepository threadRepository;

    @Autowired
    private SlackMonitoredChannelRepository monitoredChannelRepository;

    @Autowired
    private GitProviderRegistry providers;

    @Autowired
    private PersonProcessingSuppression suppression;

    @Autowired
    private SlackParticipantConsentRepository participantConsentRepository;

    @Autowired
    private ConversationFeedbackErasure conversationFeedbackErasure;

    @Autowired
    private ConversationContextFence contextFence;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private IdentityProviderRepository identityProviderRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private ProviderEventDispatch inbox;

    @Autowired
    private ProviderEventStore eventStore;

    @Autowired
    private StoredEvents storedEvents;

    @Autowired
    private PersonDataCopyFence copyFence;

    @Autowired
    private PersonDataWriteFence personWriteFence;

    @Autowired
    private SlackDataEraser dataEraser;

    private SlackStoredConnections workspaceResolver;
    private SlackRosterIdentityResolver identityResolver;
    private SlackIngestService ingestService;
    private long workspaceId;
    private long humanAccountId;

    @BeforeEach
    void setUp() {
        Workspace workspace =
                workspaceRepository.save(WorkspaceTestFixtures.activeWorkspace(Unique.name("slack-person-firewall")));
        workspaceId = workspace.getId();

        // Channel is ACTIVE (the admin/channel gate is open) so only the person firewall can differ the two authors.
        SlackMonitoredChannel channel = new SlackMonitoredChannel();
        channel.setWorkspaceId(workspaceId);
        channel.setSlackTeamId(team);
        channel.setSlackChannelId(CHANNEL);
        channel.setConsentState(ConsentState.ACTIVE);
        // Announced well before every test message ts (100.1 / 200.1 / 300.1), so the forward-only ingest invariant
        // (ts > ingest_after) is satisfied and only the person firewall differentiates the two authors.
        channel.setConsentAnnouncedAt(Instant.ofEpochSecond(1));
        channel.setIngestAfter(Instant.ofEpochSecond(1));
        monitoredChannelRepository.save(channel);

        // The two resolvers are pure lookups — mocked so the test exercises the REAL gates + REAL persistence.
        workspaceResolver = mock(SlackStoredConnections.class);
        when(workspaceResolver.resolveWorkspaceId(team)).thenReturn(Optional.of(workspaceId));
        identityResolver = mock(SlackRosterIdentityResolver.class);
        humanAccountId = Objects.requireNonNull(
                accounts.save(new Account("Allowed human")).getId());
        memberships.createMembership(workspace, humanAccountId, Membership.WorkspaceRole.MEMBER);
        when(identityResolver.displayName(anyLong(), any(), any())).thenReturn(Optional.of("A person"));
        when(identityResolver.humanAccountId(anyLong(), any(), any(), any())).thenReturn(Optional.of(humanAccountId));

        ingestService = service(messageRepository);
    }

    private SlackIngestService service(SlackMessageRepository messages) {
        return new SlackIngestService(
                workspaceResolver,
                workspaceLocks,
                monitoredChannelRepository,
                new SlackChannelConsentGate(monitoredChannelRepository),
                consentGate(),
                messages,
                threadRepository,
                identityResolver,
                new SlackChannelErasure(
                        new SlackChannelLocks(workspaceLocks, monitoredChannelRepository),
                        storedEvents,
                        threadRepository,
                        monitoredChannelRepository,
                        mock(SlackChannelConsentEventRepository.class),
                        conversationFeedbackErasure,
                        messages,
                        mock(ConversationEntryService.class),
                        contextFence,
                        event -> {},
                        (kind, refs) -> {}),
                /* conversationIngestEnabled */ true,
                new TransactionTemplate(transactionManager),
                (kind, refs) -> {});
    }

    private SlackParticipantConsentGate consentGate() {
        return new SlackParticipantConsentGate(participantConsentRepository, providers, suppression);
    }

    @Test
    void shouldLockTheInboxBeforeChannelRowsDuringAdminErasure() throws Exception {
        ingestService.ingestChannelMessage(
                team,
                CHANNEL,
                new SlackIngestService.ChannelMessage("100.1", null, ALLOWED_USER, "message before erasure"),
                EventAttempt.none());
        long event = StoredEventHandling.leased(eventStore, jdbcTemplate, workspaceId, "slack." + team + ".C1.message");
        var tx = new TransactionTemplate(transactionManager);
        var handler = HeldTransaction.holdIn(tx, jdbcTemplate, () -> {
            // The step gives way to an erasure of any test. This hold waits for that erasure and stands for the step's.
            copyFence.holdForCapture();
            assertThat(eventStore.claimStep(event, 1, "persist")).isTrue();
        });
        var erasure = CompletableFuture.runAsync(
                () -> tx.executeWithoutResult(
                        status -> ingestService.eraseChannel(workspaceId, CHANNEL, Instant.now(), EventAttempt.none())),
                Thread::startVirtualThread);
        handler.commitAfter(
                erasure,
                () -> tx.executeWithoutResult(status -> {
                    // The eraser waits for the event without already holding the rows the handler can still write.
                    assertThat(jdbcTemplate.queryForList(
                                    "SELECT id FROM slack_message WHERE workspace_id=? AND slack_channel_id=? AND slack_ts=? FOR UPDATE NOWAIT",
                                    Long.class,
                                    workspaceId,
                                    CHANNEL,
                                    "100.1"))
                            .hasSize(1);
                }));
        erasure.get(10, TimeUnit.SECONDS);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM provider_event WHERE id=?", Long.class, event))
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM slack_message WHERE workspace_id=? AND slack_channel_id=? AND slack_ts=?",
                        Long.class,
                        workspaceId,
                        CHANNEL,
                        "100.1"))
                .isZero();
    }

    @ParameterizedTest
    @EnumSource
    void shouldEraseAMessageThatWasBeingStoredWhenItsChannelIsErased(ChannelEnd end) throws Exception {
        var tx = new TransactionTemplate(transactionManager);
        var ingest = HeldTransaction.holdIn(
                tx,
                jdbcTemplate,
                () -> ingestService.ingestChannelMessage(
                        team,
                        CHANNEL,
                        new SlackIngestService.ChannelMessage("100.1", null, null, "in-flight message"),
                        EventAttempt.none()));
        var erasure = CompletableFuture.runAsync(
                () -> tx.executeWithoutResult(status -> erase(end)), Thread::startVirtualThread);
        ingest.commitAfter(erasure, () -> assertThat(erasure).isNotDone());
        erasure.get(10, TimeUnit.SECONDS);

        assertThat(messageRepository.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "100.1"))
                .isFalse();
    }

    @ParameterizedTest
    @EnumSource
    void shouldStoreNoMessageWhenItsChannelIsErasedFirst(ChannelEnd end) throws Exception {
        var tx = new TransactionTemplate(transactionManager);
        var erasure = HeldTransaction.holdIn(tx, jdbcTemplate, () -> erase(end));
        var ingest = CompletableFuture.runAsync(
                () -> ingestService.ingestChannelMessage(
                        team,
                        CHANNEL,
                        new SlackIngestService.ChannelMessage("100.1", null, ALLOWED_USER, "late message"),
                        EventAttempt.none()),
                Thread::startVirtualThread);
        erasure.commitAfter(ingest, () -> assertThat(ingest).isNotDone());
        ingest.get(10, TimeUnit.SECONDS);

        assertThat(messageRepository.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "100.1"))
                .isFalse();
    }

    /** A purge locks the workspace before the channels, so a write that held the channel first would deadlock with it. */
    @ParameterizedTest
    @EnumSource
    void shouldWaitForAWorkspacePurgeBeforeItHoldsTheChannel(ChannelWrite write) throws Exception {
        var tx = new TransactionTemplate(transactionManager);
        var purge = HeldTransaction.holdIn(
                tx,
                jdbcTemplate,
                () -> assertThat(workspaceLocks.lock(workspaceId)).isPresent(),
                () -> dataEraser.eraseWorkspace(workspaceId));
        var late = CompletableFuture.runAsync(
                () -> tx.executeWithoutResult(status -> {
                    switch (write) {
                        case MESSAGE ->
                            ingestService.ingestChannelMessage(
                                    team,
                                    CHANNEL,
                                    new SlackIngestService.ChannelMessage("100.1", null, null, "late message"),
                                    EventAttempt.none());
                        case DELETION -> ingestService.tombstoneMessage(team, CHANNEL, "100.1", EventAttempt.none());
                    }
                }),
                Thread::startVirtualThread);
        purge.commitAfter(late, () -> assertThat(late).isNotDone());
        late.get(10, TimeUnit.SECONDS);

        assertThat(messageRepository.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "100.1"))
                .isFalse();
    }

    private enum ChannelWrite {
        MESSAGE,
        DELETION
    }

    private enum ChannelEnd {
        CHANNEL_REMOVED,
        SLACK_DISCONNECTED
    }

    private void erase(ChannelEnd end) {
        switch (end) {
            case CHANNEL_REMOVED ->
                ingestService.eraseChannel(workspaceId, CHANNEL, Instant.now(), EventAttempt.none());
            case SLACK_DISCONNECTED -> dataEraser.eraseWorkspace(workspaceId);
        }
    }

    @Test
    void shouldEraseAnIngestThatWasAlreadyWritingWhenThePersonOptedOut() throws Exception {
        long slackProviderId = Objects.requireNonNull(IdentityProviderFixtures.provider(
                        identityProviderRepository, IdentityProviderType.SLACK, "https://slack.com")
                .getId());
        var tx = new TransactionTemplate(transactionManager);
        var ingest = HeldTransaction.holdIn(
                tx,
                jdbcTemplate,
                () -> ingestService.ingestChannelMessage(
                        team,
                        CHANNEL,
                        new SlackIngestService.ChannelMessage("100.1", null, ALLOWED_USER, "in-flight message"),
                        EventAttempt.none()));
        var subjects = mock(SlackConversationIdentityResolver.class);
        when(subjects.resolveLinkHolderAccountId(team, ALLOWED_USER)).thenReturn(Optional.of(humanAccountId));
        when(subjects.nativeSubject(team, ALLOWED_USER))
                .thenReturn(new PersonIdentity(slackProviderId, ALLOWED_USER, team));
        var consent = new SlackParticipantConsentService(
                participantConsentRepository,
                consentGate(),
                (kind, refs) -> {},
                new SlackPersonErasureService(
                        messageRepository,
                        threadRepository,
                        conversationFeedbackErasure,
                        mock(AgentActions.class),
                        workspaceResolver,
                        mock(GitProviderRegistry.class),
                        contextFence,
                        event -> {},
                        subjects),
                personWriteFence,
                subjects);
        var withdrawal = CompletableFuture.runAsync(
                () -> tx.executeWithoutResult(status -> consent.recordChannelMessageOptOut(
                        workspaceId, team, List.of(ALLOWED_USER), null, Instant.now())),
                Thread::startVirtualThread);
        ingest.commitAfter(withdrawal, () -> assertThat(withdrawal).isNotDone());
        withdrawal.get(10, TimeUnit.SECONDS);

        assertThat(participantConsentRepository.existsByWorkspaceIdAndSlackUserIdAndIngestionOptedOutTrue(
                        workspaceId, ALLOWED_USER))
                .isTrue();
        assertThat(messageRepository.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "100.1"))
                .isFalse();
        assertThat(threadRepository.findByWorkspaceIdAndSlackChannelIdAndSlackThreadTs(workspaceId, CHANNEL, "100.1"))
                .hasValueSatisfying(
                        thread -> assertThat(thread.getParticipantAccountIds()).isEmpty());
    }

    @Test
    void shouldFinishAnEditAfterItsBaseInsertCommittedAndRecordBothSteps() {
        var faultingMessages = mock(SlackMessageRepository.class, delegatesTo(messageRepository));
        Instant editedAt = Instant.ofEpochSecond(201);
        doThrow(new IllegalStateException("edit transaction failed"))
                .when(faultingMessages)
                .applyEdit(workspaceId, CHANNEL, "200.1", "edited body", editedAt);
        var interrupted = service(faultingMessages);
        var edit = new SlackIngestService.Edit("200.1", null, ALLOWED_USER, "edited body", "201.0");
        long delivery =
                StoredEventHandling.leased(eventStore, jdbcTemplate, workspaceId, "slack." + team + ".C1.message");

        assertThatThrownBy(() -> StoredEventHandling.dispatch(
                        inbox,
                        delivery,
                        1,
                        Instant.now(),
                        attempt -> interrupted.editMessage(team, CHANNEL, edit, attempt)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(messageRepository.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "200.1"))
                .isTrue();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT edited_at FROM slack_message WHERE workspace_id = ? AND slack_channel_id = ? AND slack_ts = ?",
                        Timestamp.class,
                        workspaceId,
                        CHANNEL,
                        "200.1"))
                .isNull();

        StoredEventHandling.dispatch(
                inbox, delivery, 1, Instant.now(), attempt -> ingestService.editMessage(team, CHANNEL, edit, attempt));
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT edited_at FROM slack_message WHERE workspace_id = ? AND slack_channel_id = ? AND slack_ts = ?",
                        Timestamp.class,
                        workspaceId,
                        CHANNEL,
                        "200.1"))
                .isEqualTo(Timestamp.from(editedAt));
        verify(identityResolver, times(1)).humanAccountId(workspaceId, team, ALLOWED_USER, "A person");
        assertThat(jdbcTemplate.queryForList(
                        "SELECT step_name FROM provider_event_step WHERE event_id = ?", String.class, delivery))
                .containsExactlyInAnyOrder("slack.message.ingest", "slack.message.edit");
    }

    @Test
    @DisplayName("an opted-out author is not stored; a non-opted-out author on the same ACTIVE channel is")
    void personFirewall_dropsOptedOutAuthor_keepsAllowedAuthor() {
        // OPTED_OUT_USER has explicitly opted out of ingestion; ALLOWED_USER has no consent row.
        participantConsentRepository.decide(workspaceId, OPTED_OUT_USER, true, Instant.now());

        ingestService.ingestChannelMessage(
                team,
                CHANNEL,
                new SlackIngestService.ChannelMessage("100.1", null, OPTED_OUT_USER, "opted-out says hi"),
                EventAttempt.none());
        ingestService.ingestChannelMessage(
                team,
                CHANNEL,
                new SlackIngestService.ChannelMessage("200.1", null, ALLOWED_USER, "allowed says hi"),
                EventAttempt.none());

        // The opted-out author's message is NOT persisted; the allowed author's IS.
        assertThat(messageRepository.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "100.1"))
                .as("opted-out author's message must be dropped by the person firewall")
                .isFalse();
        assertThat(messageRepository.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "200.1"))
                .as("non-opted-out author's message must be stored")
                .isTrue();
    }

    @Test
    @DisplayName("opting back in re-allows a previously opted-out author's ingest")
    void personFirewall_optBackIn_reallowsIngest() {
        participantConsentRepository.decide(workspaceId, OPTED_OUT_USER, true, Instant.now());
        ingestService.ingestChannelMessage(
                team,
                CHANNEL,
                new SlackIngestService.ChannelMessage("100.1", null, OPTED_OUT_USER, "while opted out"),
                EventAttempt.none());
        assertThat(messageRepository.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "100.1"))
                .isFalse();

        // Opt back in (ingestion_opted_out → false), then a fresh message from the same author is now stored.
        participantConsentRepository.decide(workspaceId, OPTED_OUT_USER, false, Instant.now());
        String later = SlackTs.ofInstant(Instant.now().plusSeconds(1));
        ingestService.ingestChannelMessage(
                team,
                CHANNEL,
                new SlackIngestService.ChannelMessage(later, null, OPTED_OUT_USER, "after opting back in"),
                EventAttempt.none());
        // A later history read offers the message from before the choice again.
        ingestService.ingestChannelMessage(
                team,
                CHANNEL,
                new SlackIngestService.ChannelMessage("100.1", null, OPTED_OUT_USER, "while opted out"),
                EventAttempt.none());

        assertThat(messageRepository.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, later))
                .as("after opting back in, the author's ingest is allowed again")
                .isTrue();
        // The message sent while opted out stays absent, also after a history read.
        assertThat(messageRepository.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "100.1"))
                .isFalse();
    }

    @Test
    void shouldStillRefuseAnOptedOutAuthorWhenSlackWasDisconnected() {
        participantConsentRepository.decide(workspaceId, OPTED_OUT_USER, true, Instant.now());
        participantConsentRepository.decide(workspaceId, ALLOWED_USER, false, Instant.now());

        dataEraser.eraseWorkspace(workspaceId);

        assertThat(consentGate().ingestionAllowed(workspaceId, team, OPTED_OUT_USER))
                .isFalse();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM slack_participant_consent WHERE workspace_id=? AND slack_user_id=?",
                        Long.class,
                        workspaceId,
                        ALLOWED_USER))
                .isEqualTo(1);
    }

    @Test
    void permanentErasureControl_survivesConsentOptIn_andDoesNotSuppressAnotherTeamOrPerson() {
        Workspace workspace = workspaceRepository.findById(workspaceId).orElseThrow();
        connectionRepository.saveAndFlush(
                new Connection(workspace.getId(), IntegrationKind.SLACK, new SlackConfig(team, null, null)));
        IdentityProvider provider = IdentityProviderFixtures.provider(
                identityProviderRepository, IdentityProviderType.SLACK, "https://slack.com");
        UUID suppressionId = databaseTestUtils.erase(Objects.requireNonNull(provider.getId()), OPTED_OUT_USER, team);
        participantConsentRepository.decide(workspaceId, OPTED_OUT_USER, false, Instant.now());

        // Sent after the opt-in, so only the erasure control can refuse it.
        String later = SlackTs.ofInstant(Instant.now().plusSeconds(1));
        ingestService.ingestChannelMessage(
                team,
                CHANNEL,
                new SlackIngestService.ChannelMessage(later, null, OPTED_OUT_USER, "must stay absent"),
                EventAttempt.none());
        ingestService.ingestChannelMessage(
                team,
                CHANNEL,
                new SlackIngestService.ChannelMessage("200.1", null, ALLOWED_USER, "unrelated person"),
                EventAttempt.none());

        assertThat(messageRepository.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, later))
                .isFalse();
        assertThat(messageRepository.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "200.1"))
                .isTrue();
        jdbcTemplate.update(
                "UPDATE identity_restriction SET provider_team_id=? WHERE id=?", team + "-OTHER", suppressionId);
        assertThat(consentGate().ingestionAllowed(workspaceId, team, OPTED_OUT_USER))
                .isTrue();
    }
}
