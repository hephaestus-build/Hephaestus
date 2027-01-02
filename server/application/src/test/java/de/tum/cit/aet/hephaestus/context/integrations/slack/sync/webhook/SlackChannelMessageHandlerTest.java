package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.StoredTeam;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.context.evidence.ConversationCopies;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentGate;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelLocks;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelMembers;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.identity.SlackRosterIdentityResolver;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackChannelContent;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackChannelErasure;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackThreadRemoval;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.events.SlackIngestService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Consumer-side handler tests. A REAL {@link SlackIngestService} is wired over mocked repositories/gates so the
 * fail-closed consent gates, forward-only watermark, participant firewall, tenant threading, and idempotency are
 * exercised end-to-end THROUGH {@link SlackChannelMessageHandler#handle}, over a real JSON deserialization of the
 * provider inbox body — i.e. the exact durable path the Slack events endpoint publishes onto.
 */
class SlackChannelMessageHandlerTest extends BaseUnitTest {

    private static final long WORKSPACE = 42L;
    /** Consent announced well before the test ts "100.1" (epoch ~100s), so the forward-only gate passes by default. */
    private static final Instant ANNOUNCED_BEFORE = Instant.ofEpochSecond(50);
    /** The monitoring period began before the test ts "100.1": live ingest reads this floor, not the announcement. */
    private static final Instant INGEST_AFTER_BEFORE = Instant.ofEpochSecond(50);

    @Mock
    private WorkspaceLocks workspaceLocks;

    @Mock
    private MessageHistory history;

    @Mock
    private SlackMonitoredChannelRepository monitoredChannelRepository;

    @Mock
    private SlackChannelConsentGate consentGate;

    @Mock
    private SlackParticipantConsentGate participantConsentGate;

    @Mock
    private SlackMessageRepository messageRepository;

    @Mock
    private SlackThreadRepository threadRepository;

    @Mock
    private SlackRosterIdentityResolver identityResolver;

    @Mock
    private ItemErasure erasure;

    private SlackChannelMessageHandler handler;

    @BeforeEach
    void setUp() {
        lenient().when(workspaceLocks.holdActive(anyLong())).thenReturn(true);
        lenient()
                .when(monitoredChannelRepository.holdForWrite(anyLong(), any()))
                .thenReturn(Optional.of(1L));
        SlackIngestService ingestService = new SlackIngestService(
                history,
                workspaceLocks,
                monitoredChannelRepository,
                consentGate,
                participantConsentGate,
                messageRepository,
                threadRepository,
                identityResolver,
                new SlackChannelErasure(
                        new SlackChannelLocks(workspaceLocks, monitoredChannelRepository),
                        mock(StoredEvents.class),
                        monitoredChannelRepository,
                        mock(SlackChannelConsentEventRepository.class),
                        new SlackChannelContent(
                                threadRepository,
                                mock(SlackThreadRemoval.class),
                                List.of(erasure),
                                messageRepository,
                                mock(SlackChannelMembers.class)),
                        mock(ConversationContextLocks.class),
                        mock(ConversationCopies.class),
                        event -> {},
                        (kind, refs) -> {}),
                true, // conversation-ingest capability on
                new TransactionTemplate(mock(PlatformTransactionManager.class)),
                (kind, refs) -> {});
        handler = new SlackChannelMessageHandler(ingestService, mock(SlackQuestions.class));
    }

    /** A handler whose ingest service has the conversation-ingest kill switch OFF (fail-closed layer 1). */
    private SlackChannelMessageHandler handlerWithIngestDisabled() {
        SlackIngestService ingestService = new SlackIngestService(
                history,
                workspaceLocks,
                monitoredChannelRepository,
                consentGate,
                participantConsentGate,
                messageRepository,
                threadRepository,
                identityResolver,
                new SlackChannelErasure(
                        new SlackChannelLocks(workspaceLocks, monitoredChannelRepository),
                        mock(StoredEvents.class),
                        monitoredChannelRepository,
                        mock(SlackChannelConsentEventRepository.class),
                        new SlackChannelContent(
                                threadRepository,
                                mock(SlackThreadRemoval.class),
                                List.of(erasure),
                                messageRepository,
                                mock(SlackChannelMembers.class)),
                        mock(ConversationContextLocks.class),
                        mock(ConversationCopies.class),
                        event -> {},
                        (kind, refs) -> {}),
                false, // conversation-ingest capability OFF
                new TransactionTemplate(mock(PlatformTransactionManager.class)),
                (kind, refs) -> {});
        return new SlackChannelMessageHandler(ingestService, mock(SlackQuestions.class));
    }

    private static Event inboxMessage(String body) {
        return new Event("slack", "message", WORKSPACE, Instant.now(), body, null, 1L);
    }

    private static void handle(SlackChannelMessageHandler handler, Event event) {
        TestEventAttempt.configure(handler, new PassThroughTransactionTemplate());
        assertThat(handler.handle(event, TestEventAttempt.receivedAt(event.receivedAt())))
                .isInstanceOf(EventHandler.Answer.Done.class);
    }

    private static final String PLAIN_MESSAGE = """
        {"type":"event_callback","team_id":"T1","event":{
          "type":"message","channel_type":"channel","channel":"C1","user":"U1","ts":"100.1","thread_ts":"100.0","text":"hello"}}
        """;

    private void stubActiveConsentedChannel() {
        when(consentGate.ingestAllowed(new Receiver(WORKSPACE, 1L), "T1", "C1")).thenReturn(true);
        when(monitoredChannelRepository.readIngestAfter(WORKSPACE, "C1")).thenReturn(Optional.of(INGEST_AFTER_BEFORE));
        when(participantConsentGate.ingestionAllowed(WORKSPACE, "T1", "U1")).thenReturn(true);
        when(identityResolver.displayName(WORKSPACE, "T1", "U1")).thenReturn(Optional.of("A person"));
        when(participantConsentGate.admitIngestionWrite(eq(WORKSPACE), eq("T1"), eq("U1"), anyString()))
                .thenReturn(true);
        when(identityResolver.humanAccountId(WORKSPACE, "T1", "U1", "A person")).thenReturn(Optional.of(7L));
    }

    @Test
    void plainChannelMessage_isStored_underTheResolvedWorkspace() {
        stubActiveConsentedChannel();
        when(messageRepository.insertIfAbsent(eq(WORKSPACE), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(1);

        handle(handler, inboxMessage(PLAIN_MESSAGE));

        // Tenant isolation: the write carries the resolved workspace id, and the thread projection fires once.
        verify(messageRepository).insertIfAbsent(WORKSPACE, "T1", "C1", "100.1", "100.0", "U1", 7L, "hello");
        verify(threadRepository).upsertOnMessage(WORKSPACE, "T1", "C1", "100.0", "100.1", 7L);
    }

    @Test
    void reDelivery_isIdempotent_noDoubleEffect() {
        stubActiveConsentedChannel();
        // insertIfAbsent is ON CONFLICT DO NOTHING: 1 row the first delivery, 0 on the redelivered duplicate.
        when(messageRepository.insertIfAbsent(eq(WORKSPACE), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(1)
                .thenReturn(0);

        handle(handler, inboxMessage(PLAIN_MESSAGE));
        handle(handler, inboxMessage(PLAIN_MESSAGE));

        // Both deliveries attempt the insert, but the committed effect (thread projection) runs EXACTLY once.
        verify(messageRepository, times(2))
                .insertIfAbsent(eq(WORKSPACE), any(), any(), any(), any(), any(), any(), any());
        verify(threadRepository, times(1)).upsertOnMessage(anyLong(), any(), any(), any(), any(), any());
    }

    @Test
    void transientFailureThenSuccess_appliesExactlyOnce_withNoLoss() {
        stubActiveConsentedChannel();
        // First delivery: a transient DB error on insert. The handler must PROPAGATE it so the consumer NAKs and
        // provider inbox redelivers; a claim recorded before the effect would lose the message here. Second delivery:
        // success.
        when(messageRepository.insertIfAbsent(eq(WORKSPACE), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new RuntimeException("transient db error"))
                .thenReturn(1);

        assertThatThrownBy(() -> handle(handler, inboxMessage(PLAIN_MESSAGE)))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("transient");
        // No projection on the failed attempt.
        verify(threadRepository, never()).upsertOnMessage(anyLong(), any(), any(), any(), any(), any());

        // Redelivery succeeds; the effect applies exactly once.
        handle(handler, inboxMessage(PLAIN_MESSAGE));
        verify(threadRepository, times(1)).upsertOnMessage(WORKSPACE, "T1", "C1", "100.0", "100.1", 7L);
    }

    @Test
    void nonActiveChannel_failsClosed_storesNothing() {
        when(consentGate.ingestAllowed(new Receiver(WORKSPACE, 1L), "T1", "C1"))
                .thenReturn(false); // PENDING/PAUSED/REVOKED

        handle(handler, inboxMessage(PLAIN_MESSAGE));

        verify(messageRepository, never()).insertIfAbsent(anyLong(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void botMessage_isIgnored() {
        handle(handler, inboxMessage("""
            {"type":"event_callback","team_id":"T1","event":{
              "type":"message","channel_type":"channel","channel":"C1","bot_id":"B1","ts":"100.1","text":"beep"}}
            """));

        verify(messageRepository, never()).insertIfAbsent(anyLong(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void threadBroadcast_isIngestedLikeAPlainMessage() {
        stubActiveConsentedChannel();
        when(messageRepository.insertIfAbsent(eq(WORKSPACE), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(1);

        // A thread reply also broadcast to the channel arrives with subtype "thread_broadcast" but carries a real
        // author + ts + text, so it must ingest — not be dropped by the non-content subtype no-op.
        handle(handler, inboxMessage("""
            {"type":"event_callback","team_id":"T1","event":{
              "type":"message","subtype":"thread_broadcast","channel_type":"channel","channel":"C1",
              "user":"U1","ts":"100.1","thread_ts":"100.0","text":"broadcast reply"}}
            """));

        verify(messageRepository).insertIfAbsent(WORKSPACE, "T1", "C1", "100.1", "100.0", "U1", 7L, "broadcast reply");
        verify(threadRepository).upsertOnMessage(WORKSPACE, "T1", "C1", "100.0", "100.1", 7L);
    }

    @Test
    void messageChanged_editsStoredText() {
        when(history.findStored(WORKSPACE)).thenReturn(List.of(new StoredTeam(WORKSPACE, 1L, "T1", null, false)));
        // Row-exists happy path: the scoped UPDATE touches 1 row, so editMessage returns without re-ingesting.
        when(messageRepository.applyEdit(
                        eq(WORKSPACE), eq("T1"), eq("C1"), eq("100.1"), eq("edited body"), any(Instant.class)))
                .thenReturn(1);

        handle(handler, inboxMessage("""
            {"type":"event_callback","team_id":"T1","event":{
              "type":"message","subtype":"message_changed","channel":"C1","ts":"200.9",
              "message":{"ts":"100.1","user":"U1","text":"edited body","edited":{"user":"U1","ts":"300.5"}}}}
            """));

        verify(messageRepository)
                .applyEdit(WORKSPACE, "T1", "C1", "100.1", "edited body", Instant.ofEpochSecond(300, 500_000_000));
        // Row existed → no re-ingest.
        verify(messageRepository, never()).insertIfAbsent(anyLong(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void messageChanged_withoutAnEdit_changesNothing() {
        // Slack also sends message_changed when a reply or an unfurl changes the message; its author edited nothing.
        handle(handler, inboxMessage("""
            {"type":"event_callback","team_id":"T1","event":{
              "type":"message","subtype":"message_changed","channel":"C1","ts":"200.9",
              "message":{"ts":"100.1","user":"U1","text":"original body","reply_count":2}}}
            """));

        verify(messageRepository, never()).applyEdit(anyLong(), any(), any(), any(), any(), any());
        verify(messageRepository, never()).insertIfAbsent(anyLong(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void messageChanged_beforeBaseInsert_isDurable() {
        when(history.findStored(WORKSPACE)).thenReturn(List.of(new StoredTeam(WORKSPACE, 1L, "T1", null, false)));
        stubActiveConsentedChannel();
        // The base insert has not arrived: the scoped UPDATE touches 0 rows and the row is genuinely absent, so the
        // edited body is routed back through the full consent stack (re-ingest), storing the EDITED text durably.
        when(messageRepository.applyEdit(
                        eq(WORKSPACE), eq("T1"), eq("C1"), eq("100.1"), eq("edited body"), any(Instant.class)))
                .thenReturn(0);
        when(messageRepository.existsByWorkspaceIdAndSlackTeamIdAndSlackChannelIdAndSlackTs(
                        WORKSPACE, "T1", "C1", "100.1"))
                .thenReturn(false);
        when(messageRepository.insertIfAbsent(eq(WORKSPACE), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(1);

        handle(handler, inboxMessage("""
            {"type":"event_callback","team_id":"T1","event":{
              "type":"message","subtype":"message_changed","channel":"C1","ts":"200.9",
              "message":{"ts":"100.1","user":"U1","thread_ts":"100.0","text":"edited body","edited":{"user":"U1","ts":"300.5"}}}}
            """));

        // Re-ingest ran through the gated path and persisted the EDITED text under the resolved workspace + member id.
        verify(messageRepository).insertIfAbsent(WORKSPACE, "T1", "C1", "100.1", "100.0", "U1", 7L, "edited body");
    }

    @Test
    void messageChanged_afterTombstone_staysTombstoned() {
        when(history.findStored(WORKSPACE)).thenReturn(List.of(new StoredTeam(WORKSPACE, 1L, "T1", null, false)));
        // The row exists but is tombstoned: applyEdit no-ops (deleted_at IS NULL guard) AND existsBy is true, so the
        // edit must NOT re-ingest — a tombstone is never resurrected by a late edit.
        when(messageRepository.applyEdit(eq(WORKSPACE), eq("T1"), eq("C1"), eq("100.1"), any(), any(Instant.class)))
                .thenReturn(0);
        when(messageRepository.existsByWorkspaceIdAndSlackTeamIdAndSlackChannelIdAndSlackTs(
                        WORKSPACE, "T1", "C1", "100.1"))
                .thenReturn(true);

        handle(handler, inboxMessage("""
            {"type":"event_callback","team_id":"T1","event":{
              "type":"message","subtype":"message_changed","channel":"C1","ts":"200.9",
              "message":{"ts":"100.1","user":"U1","text":"edited body","edited":{"user":"U1","ts":"300.5"}}}}
            """));

        verify(messageRepository, never()).insertIfAbsent(anyLong(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void flagOff_editMessage_doesNothing() {
        handler = handlerWithIngestDisabled();

        handle(handler, inboxMessage("""
            {"type":"event_callback","team_id":"T1","event":{
              "type":"message","subtype":"message_changed","channel":"C1","ts":"200.9",
              "message":{"ts":"100.1","user":"U1","text":"edited body","edited":{"user":"U1","ts":"300.5"}}}}
            """));

        // Kill switch off: the edit path short-circuits before resolving the tenant or touching persistence.
        verifyNoInteractions(consentGate, history);
        verify(messageRepository, never()).applyEdit(anyLong(), any(), any(), any(), any(), any(Instant.class));
        verify(messageRepository, never()).insertIfAbsent(anyLong(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void flagOff_tombstone_doesNothing() {
        handler = handlerWithIngestDisabled();

        handle(handler, inboxMessage("""
            {"type":"event_callback","team_id":"T1","event":{
              "type":"message","subtype":"message_deleted","channel":"C1","ts":"200.9","deleted_ts":"100.1"}}
            """));

        verifyNoInteractions(consentGate, history);
        verify(messageRepository, never()).tombstone(anyLong(), any(), any(), any(), any(Instant.class));
    }

    /**
     * The tombstone path applies in every consent state (a delete must erase a copy stored while ACTIVE even if the
     * channel is now PAUSED); only a channel that was never announced holds nothing. No participant gate.
     */
    private void stubAnnouncedChannelForTombstone() {
        when(history.findStored(WORKSPACE)).thenReturn(List.of(new StoredTeam(WORKSPACE, 1L, "T1", null, false)));
        when(monitoredChannelRepository.findConsentAnnouncedAt(WORKSPACE, "T1", "C1"))
                .thenReturn(Optional.of(ANNOUNCED_BEFORE));
    }

    @Test
    void messageDeleted_tombstonesOnDeletedTs_notEventTs() {
        stubAnnouncedChannelForTombstone();

        handle(handler, inboxMessage("""
            {"type":"event_callback","team_id":"T1","event":{
              "type":"message","subtype":"message_deleted","channel":"C1","ts":"200.9","deleted_ts":"100.1"}}
            """));

        // Keyed on the deleted message's ts (100.1), carrying the team id for the durable upsert.
        verify(messageRepository).tombstone(eq(WORKSPACE), eq("T1"), eq("C1"), eq("100.1"), any(Instant.class));
    }

    @Test
    void messageDeleted_fallsBackToPreviousMessageTs() {
        stubAnnouncedChannelForTombstone();

        handle(handler, inboxMessage("""
            {"type":"event_callback","team_id":"T1","event":{
              "type":"message","subtype":"message_deleted","channel":"C1","ts":"200.9","previous_message":{"ts":"150.2"}}}
            """));

        verify(messageRepository).tombstone(eq(WORKSPACE), eq("T1"), eq("C1"), eq("150.2"), any(Instant.class));
    }

    @Test
    void messageDeleted_onPausedChannel_stillTombstones() {
        // PAUSED retains rows stored while the channel was ACTIVE; the author's delete must erase our copy anyway,
        // so the tombstone deliberately ignores the consent state (the gate mock is never consulted).
        stubAnnouncedChannelForTombstone();

        handle(handler, inboxMessage("""
            {"type":"event_callback","team_id":"T1","event":{
              "type":"message","subtype":"message_deleted","channel":"C1","ts":"200.9","deleted_ts":"100.1"}}
            """));

        verify(messageRepository).tombstone(eq(WORKSPACE), eq("T1"), eq("C1"), eq("100.1"), any(Instant.class));
    }

    @Test
    void shouldTombstoneAMessageFromBeforeTheAnnouncement() {
        when(history.findStored(WORKSPACE)).thenReturn(List.of(new StoredTeam(WORKSPACE, 1L, "T1", null, false)));
        when(monitoredChannelRepository.findConsentAnnouncedAt(WORKSPACE, "T1", "C1"))
                .thenReturn(Optional.of(Instant.ofEpochSecond(1_000L)));

        handle(handler, inboxMessage("""
            {"type":"event_callback","team_id":"T1","event":{
              "type":"message","subtype":"message_deleted","channel":"C1","ts":"2000.9","deleted_ts":"100.1"}}
            """));

        verify(messageRepository).tombstone(eq(WORKSPACE), eq("T1"), eq("C1"), eq("100.1"), any(Instant.class));
    }

    @Test
    void messageDeleted_onNeverAnnouncedChannel_tombstonesNothing() {
        when(history.findStored(WORKSPACE)).thenReturn(List.of(new StoredTeam(WORKSPACE, 1L, "T1", null, false)));
        when(monitoredChannelRepository.findConsentAnnouncedAt(WORKSPACE, "T1", "C1"))
                .thenReturn(Optional.empty());

        handle(handler, inboxMessage("""
            {"type":"event_callback","team_id":"T1","event":{
              "type":"message","subtype":"message_deleted","channel":"C1","ts":"200.9","deleted_ts":"100.1"}}
            """));

        // Nothing was ever stored on a never-announced channel; no contentless tombstone row is created.
        verify(messageRepository, never()).tombstone(anyLong(), any(), any(), any(), any(Instant.class));
    }

    @Test
    void fileShareWithComment_isStored() {
        // The upload's accompanying text is conversational content; the file itself is never persisted (only the
        // text column exists).
        stubActiveConsentedChannel();

        handle(handler, inboxMessage("""
            {"type":"event_callback","team_id":"T1","event":{
              "type":"message","subtype":"file_share","channel_type":"channel","channel":"C1","user":"U1","ts":"100.1",
              "text":"here is the failing trace - race?","files":[{"id":"F1"}]}}
            """));

        verify(messageRepository)
                .insertIfAbsent(
                        eq(WORKSPACE),
                        eq("T1"),
                        eq("C1"),
                        eq("100.1"),
                        eq(null),
                        eq("U1"),
                        eq(7L),
                        eq("here is the failing trace - race?"));
    }

    @Test
    void fileShareWithoutComment_storesNothing() {
        handle(handler, inboxMessage("""
            {"type":"event_callback","team_id":"T1","event":{
              "type":"message","subtype":"file_share","channel_type":"channel","channel":"C1","user":"U1","ts":"100.1",
              "text":"","files":[{"id":"F1"}]}}
            """));

        verify(messageRepository, never()).insertIfAbsent(anyLong(), any(), any(), any(), any(), any(), any(), any());
    }
}
