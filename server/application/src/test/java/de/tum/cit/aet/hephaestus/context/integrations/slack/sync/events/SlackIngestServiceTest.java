package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.StoredTeam;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.context.evidence.ConversationCopies;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentGate;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelLocks;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelMembers;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackDependencies;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.identity.SlackRosterIdentityResolver;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackChannelContent;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackChannelErasure;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackThreadRemoval;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.events.SlackIngestService.MessageChange;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.NativeId;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.RecordingPrivacyJournal;
import de.tum.cit.aet.hephaestus.testconfig.RecordingPrivacyJournal.Fact;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Ingest write-path unit tests. Deterministic: the repositories and the identity resolver are mocked, so
 * these lock the consent gate (only ACTIVE channels flow content), the author→member firewall stamp, and the
 * thread upsert bookkeeping. Content from a channel that is not ACTIVE is never persisted.
 */
class SlackIngestServiceTest extends BaseUnitTest {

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
    private SlackThreadRemoval threadRemoval;

    @Mock
    private SlackRosterIdentityResolver identityResolver;

    @Mock
    private ItemErasure erasure;

    @Mock
    private ConversationCopies mentors;

    /**
     * The start of the current monitoring period ({@code ingest_after}), well before the test messages (ts "100.1"),
     * so the live floor passes. Live ingest reads only this floor, never the reconciliation watermark.
     */
    private static final Instant INGEST_AFTER = Instant.ofEpochSecond(1);

    private final List<Object> events = new ArrayList<>();

    private final RecordingPrivacyJournal journal = new RecordingPrivacyJournal();

    private SlackIngestService service;

    /** Construct the service with the channel-ingest capability flag in the given state. */
    private SlackIngestService serviceWithFlag(boolean conversationIngestEnabled) {
        return new SlackIngestService(
                history,
                workspaceLocks,
                monitoredChannelRepository,
                consentGate,
                participantConsentGate,
                messageRepository,
                threadRepository,
                identityResolver,
                channelErasure(),
                conversationIngestEnabled,
                new TransactionTemplate(mock(PlatformTransactionManager.class)),
                journal);
    }

    private SlackChannelErasure channelErasure() {
        return new SlackChannelErasure(
                new SlackChannelLocks(workspaceLocks, monitoredChannelRepository),
                mock(StoredEvents.class),
                monitoredChannelRepository,
                mock(SlackChannelConsentEventRepository.class),
                new SlackChannelContent(
                        threadRepository,
                        threadRemoval,
                        List.of(erasure),
                        messageRepository,
                        mock(SlackChannelMembers.class)),
                mock(ConversationContextLocks.class),
                mentors,
                events::add,
                journal);
    }

    @BeforeEach
    void setUp() {
        lenient().when(workspaceLocks.holdActive(anyLong())).thenReturn(true);
        lenient()
                .when(monitoredChannelRepository.holdForWrite(anyLong(), any()))
                .thenReturn(Optional.of(1L));
        // Every case drives the flag EXPLICITLY (never the @Value default): existing behavior is exercised with the
        // capability enabled here, and the disabled kill-switch is covered explicitly by flagOff_* below.
        service = serviceWithFlag(true);
    }

    @Test
    void flagOff_channelMessage_isCompletelyDormant_storesNothingAndDoesNotEvenDiscover() {
        // Capability kill-switch (fail-closed layer 1), driven explicitly OFF. Even a well-formed message on what
        // would be an ACTIVE channel must not touch any collaborator: no workspace resolution, no discovery row, no
        // consent check, no store. Remove the flag gate and this test fails (the consent gate would be asked).
        SlackIngestService disabled = serviceWithFlag(false);

        disabled.ingestChannelMessage(
                new Receiver(7L, 1L),
                "T1",
                "C1",
                new SlackIngestService.ChannelMessage("100.1", "99.0", "U1", "hi"),
                EventSteps.untracked());

        verifyNoInteractions(
                history,
                monitoredChannelRepository,
                consentGate,
                participantConsentGate,
                messageRepository,
                threadRepository,
                identityResolver);
    }

    @Test
    void shouldLogTheIdsOfAnEditThatReplacedStoredWordsAndNothingForAStaleEdit() {
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        Logger logger = (Logger) LoggerFactory.getLogger(SlackIngestService.class);
        logger.addAppender(appender);
        try {
            when(messageRepository.findIdOf(7L, "T1", "C1", "100.1")).thenReturn(Optional.of(42L));
            when(messageRepository.applyEdit(eq(7L), eq("T1"), eq("C1"), eq("100.1"), eq("New words"), any()))
                    .thenReturn(1, 0);

            var edit = new SlackIngestService.Edit("100.1", null, "U1", "New words", "200.1");
            service.refreshEdit(7L, "T1", "C1", edit, EventSteps.untracked());
            service.refreshEdit(7L, "T1", "C1", edit, EventSteps.untracked());

            var changes = appender.list.stream()
                    .filter(event -> event.getKeyValuePairs() != null
                            && event.getKeyValuePairs().stream()
                                    .anyMatch(pair -> "event.name".equals(pair.key)
                                            && "slack.message_changed".equals(pair.value)))
                    .toList();
            assertThat(changes).as("only the edit that replaced words").hasSize(1);
            assertThat(changes.getFirst().getKeyValuePairs())
                    .anySatisfy(pair -> {
                        assertThat(pair.key).isEqualTo("slack.message.id");
                        assertThat(pair.value).isEqualTo(42L);
                    })
                    .anySatisfy(pair -> {
                        assertThat(pair.key).isEqualTo("slack.message.change");
                        assertThat(pair.value).isEqualTo("EDITED");
                    });
            assertThat(changes.getFirst().getFormattedMessage()
                            + changes.getFirst().getKeyValuePairs())
                    .doesNotContain("New words");
            assertThat(journal.facts())
                    .as("only the edit that replaced words")
                    .containsExactly(
                            new Fact(PrivacyJournalKind.SLACK_MESSAGE_CHANGED, stored("100.1", MessageChange.EDITED)));
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void shouldRefuseWhenTheInstallationChangesWhileSlackAnswers() {
        when(consentGate.ingestAllowed(new Receiver(7L, 1L), "T1", "C1")).thenReturn(true, false);
        when(monitoredChannelRepository.readIngestAfter(anyLong(), eq("C1"))).thenReturn(Optional.of(INGEST_AFTER));
        when(participantConsentGate.ingestionAllowed(anyLong(), eq("T1"), eq("U1")))
                .thenReturn(true);
        when(identityResolver.displayName(7L, "T1", "U1")).thenReturn(Optional.of("Ada"));

        service.ingestChannelMessage(
                new Receiver(7L, 1L),
                "T1",
                "C1",
                new SlackIngestService.ChannelMessage("100.1", null, "U1", "hi"),
                EventSteps.untracked());

        verify(messageRepository, never()).insertIfAbsent(anyLong(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void nonActiveChannel_failsClosed_storesNothing() {
        when(consentGate.ingestAllowed(new Receiver(7L, 1L), "T1", "C1")).thenReturn(false);

        service.ingestChannelMessage(
                new Receiver(7L, 1L),
                "T1",
                "C1",
                new SlackIngestService.ChannelMessage("100.1", null, "U1", "hi"),
                EventSteps.untracked());

        // The message and thread are NOT persisted until consent is ACTIVE.
        verify(messageRepository, never()).insertIfAbsent(anyLong(), any(), any(), any(), any(), any(), any(), any());
        verify(threadRepository, never()).upsertOnMessage(anyLong(), any(), any(), any(), any(), any());
    }

    @Test
    void lateProviderMessageFromBeforeTheMonitoringPeriodFloorIsNotStored() {
        // A failed activation's gap, or a pause, leaves messages that predate the current monitoring period. A late
        // provider delivery of one must not enter, even though the channel is ACTIVE again.
        when(consentGate.ingestAllowed(new Receiver(7L, 1L), "T1", "C1")).thenReturn(true);
        when(monitoredChannelRepository.readIngestAfter(7L, "C1")).thenReturn(Optional.of(Instant.ofEpochSecond(200)));

        service.ingestChannelMessage(
                new Receiver(7L, 1L),
                "T1",
                "C1",
                new SlackIngestService.ChannelMessage("150.000000", null, "U1", "written while monitoring was off"),
                EventSteps.untracked());

        verifyNoInteractions(participantConsentGate);
        verify(messageRepository, never()).insertIfAbsent(anyLong(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void delayedReplyToOldThreadAfterTheFloorIsStoredWhileReconciliationHasAdvancedPastIt() {
        // The reconciliation watermark advances to the newest message of a synced window (here far past the reply).
        // A reply to an old thread can still arrive late with a ts between the monitoring-period floor and that
        // watermark. It was posted while monitoring was on, so it is stored. Live ingest cannot read the watermark:
        // the repository has no such read, and this test stubs only the floor.
        when(consentGate.ingestAllowed(new Receiver(7L, 1L), "T1", "C1")).thenReturn(true);
        when(monitoredChannelRepository.readIngestAfter(7L, "C1")).thenReturn(Optional.of(INGEST_AFTER));
        when(participantConsentGate.ingestionAllowed(7L, "T1", "U1")).thenReturn(true);
        when(identityResolver.displayName(7L, "T1", "U1")).thenReturn(Optional.of("A person"));
        when(participantConsentGate.admitIngestionWrite(eq(7L), eq("T1"), eq("U1"), anyString()))
                .thenReturn(true);
        when(identityResolver.humanAccountId(7L, "T1", "U1", "A person")).thenReturn(Optional.of(42L));
        when(messageRepository.insertIfAbsent(7L, "T1", "C1", "300.000000", "100.000000", "U1", 42L, "late reply"))
                .thenReturn(1);

        service.ingestChannelMessage(
                new Receiver(7L, 1L),
                "T1",
                "C1",
                new SlackIngestService.ChannelMessage("300.000000", "100.000000", "U1", "late reply"),
                EventSteps.untracked());

        verify(messageRepository).insertIfAbsent(7L, "T1", "C1", "300.000000", "100.000000", "U1", 42L, "late reply");
        verify(threadRepository).upsertOnMessage(7L, "T1", "C1", "100.000000", "300.000000", 42L);
    }

    @Test
    void activeChannel_authorOptedOut_isNotStored_evenOnActiveChannel() {
        // The person firewall: capability ON + channel ACTIVE, but this individual opted out of ingestion → nothing
        // is stored.
        when(consentGate.ingestAllowed(new Receiver(7L, 1L), "T1", "C1")).thenReturn(true);
        when(monitoredChannelRepository.readIngestAfter(7L, "C1")).thenReturn(Optional.of(INGEST_AFTER));
        when(participantConsentGate.ingestionAllowed(7L, "T1", "U1")).thenReturn(false);

        service.ingestChannelMessage(
                new Receiver(7L, 1L),
                "T1",
                "C1",
                new SlackIngestService.ChannelMessage("100.1", "99.0", "U1", "hi"),
                EventSteps.untracked());

        // The store does not happen; the identity resolver is never even consulted.
        verify(messageRepository, never()).insertIfAbsent(anyLong(), any(), any(), any(), any(), any(), any(), any());
        verify(threadRepository, never()).upsertOnMessage(anyLong(), any(), any(), any(), any(), any());
    }

    @Test
    void activeChannel_messageBeforeIngestFloor_isNotStored_andPersonGateNotEvenConsulted() {
        // Forward-only invariant: on an ACTIVE channel, a message whose ts predates ingest_after is never stored —
        // history from before the current monitoring period stays out. The check fires BEFORE the person firewall,
        // so the participant gate is not even consulted.
        when(consentGate.ingestAllowed(new Receiver(7L, 1L), "T1", "C1")).thenReturn(true);
        // The floor is AFTER the message ts (100.1) → the message predates the monitoring period and must not enter.
        when(monitoredChannelRepository.readIngestAfter(7L, "C1")).thenReturn(Optional.of(Instant.ofEpochSecond(200)));

        service.ingestChannelMessage(
                new Receiver(7L, 1L),
                "T1",
                "C1",
                new SlackIngestService.ChannelMessage("100.1", null, "U1", "old"),
                EventSteps.untracked());

        verifyNoInteractions(participantConsentGate);
        verify(messageRepository, never()).insertIfAbsent(anyLong(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void activeChannel_messageTsEqualsIngestFloor_isNotStored_forwardOnlyIsStrict() {
        // Forward-only is STRICT (ts > floor), not ts >= floor. A message posted at the exact instant of the floor
        // (ts == ingest_after) is outside the monitoring period and must NOT be stored.
        when(consentGate.ingestAllowed(new Receiver(7L, 1L), "T1", "C1")).thenReturn(true);
        // Floor stamped at epoch-second 100; the message ts "100.0" parses to the same fractional epoch.
        when(monitoredChannelRepository.readIngestAfter(7L, "C1")).thenReturn(Optional.of(Instant.ofEpochSecond(100)));

        service.ingestChannelMessage(
                new Receiver(7L, 1L),
                "T1",
                "C1",
                new SlackIngestService.ChannelMessage("100.0", null, "U1", "at the announcement instant"),
                EventSteps.untracked());

        verifyNoInteractions(participantConsentGate);
        verify(messageRepository, never()).insertIfAbsent(anyLong(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void activeChannel_missingIngestFloor_failsClosed() {
        // An ACTIVE channel always has a floor from activation or resume; a missing floor is an inconsistency and must
        // fail closed (store nothing) rather than fall through to ingest unbounded history.
        when(consentGate.ingestAllowed(new Receiver(7L, 1L), "T1", "C1")).thenReturn(true);
        when(monitoredChannelRepository.readIngestAfter(7L, "C1")).thenReturn(Optional.empty());

        service.ingestChannelMessage(
                new Receiver(7L, 1L),
                "T1",
                "C1",
                new SlackIngestService.ChannelMessage("100.1", null, "U1", "hi"),
                EventSteps.untracked());

        verifyNoInteractions(participantConsentGate);
        verify(messageRepository, never()).insertIfAbsent(anyLong(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void activeChannel_stampsResolvedMemberIdAndUpsertsThread() {
        when(consentGate.ingestAllowed(new Receiver(7L, 1L), "T1", "C1")).thenReturn(true);
        when(monitoredChannelRepository.readIngestAfter(7L, "C1")).thenReturn(Optional.of(INGEST_AFTER));
        when(participantConsentGate.ingestionAllowed(7L, "T1", "U1")).thenReturn(true);
        when(identityResolver.displayName(7L, "T1", "U1")).thenReturn(Optional.of("A person"));
        when(participantConsentGate.admitIngestionWrite(eq(7L), eq("T1"), eq("U1"), anyString()))
                .thenReturn(true);
        when(identityResolver.humanAccountId(7L, "T1", "U1", "A person")).thenReturn(Optional.of(42L));
        when(messageRepository.insertIfAbsent(7L, "T1", "C1", "100.1", "99.0", "U1", 42L, "hi"))
                .thenReturn(1);

        service.ingestChannelMessage(
                new Receiver(7L, 1L),
                "T1",
                "C1",
                new SlackIngestService.ChannelMessage("100.1", "99.0", "U1", "hi"),
                EventSteps.untracked());

        verify(messageRepository).insertIfAbsent(7L, "T1", "C1", "100.1", "99.0", "U1", 42L, "hi");
        // thread_ts is the reply's parent (99.0); the new message's own ts (100.1) advances the window.
        verify(threadRepository).upsertOnMessage(7L, "T1", "C1", "99.0", "100.1", 42L);
    }

    @Test
    void activeChannel_rootMessageUsesOwnTsAsThreadTs() {
        when(consentGate.ingestAllowed(new Receiver(7L, 1L), "T1", "C1")).thenReturn(true);
        when(monitoredChannelRepository.readIngestAfter(7L, "C1")).thenReturn(Optional.of(INGEST_AFTER));
        when(participantConsentGate.ingestionAllowed(7L, "T1", "U1")).thenReturn(true);
        when(identityResolver.displayName(7L, "T1", "U1")).thenReturn(Optional.of("A person"));
        when(participantConsentGate.admitIngestionWrite(eq(7L), eq("T1"), eq("U1"), anyString()))
                .thenReturn(true);
        when(identityResolver.humanAccountId(7L, "T1", "U1", "A person")).thenReturn(Optional.of(42L));
        when(messageRepository.insertIfAbsent(
                        eq(7L), eq("T1"), eq("C1"), eq("100.1"), isNull(), eq("U1"), eq(42L), eq("hi")))
                .thenReturn(1);

        service.ingestChannelMessage(
                new Receiver(7L, 1L),
                "T1",
                "C1",
                new SlackIngestService.ChannelMessage("100.1", null, "U1", "hi"),
                EventSteps.untracked());

        // A root message uses its own timestamp and retains its roster account.
        verify(threadRepository).upsertOnMessage(7L, "T1", "C1", "100.1", "100.1", 42L);
    }

    @Test
    void shouldRecordTheDeletedMessageWhenItsAuthorDeletesAStoredMessage() {
        when(history.findStored(7L)).thenReturn(List.of(new StoredTeam(7L, 1L, "T1", null, false)));
        when(monitoredChannelRepository.findConsentAnnouncedAt(7L, "T1", "C1")).thenReturn(Optional.of(INGEST_AFTER));
        when(messageRepository.findIdOf(7L, "T1", "C1", "100.1")).thenReturn(Optional.of(42L));
        when(messageRepository.findIdOf(7L, "T1", "C1", "100.2")).thenReturn(Optional.empty());

        service.tombstoneMessage(
                new Receiver(7L, 1L),
                "T1",
                "C1",
                new SlackIngestService.Deletion("100.1", null),
                EventSteps.untracked());
        // A message that was never stored has no words to erase again.
        service.tombstoneMessage(
                new Receiver(7L, 1L),
                "T1",
                "C1",
                new SlackIngestService.Deletion("100.2", null),
                EventSteps.untracked());

        assertThat(events).containsExactly(new SourceErased(7, SlackDependencies.message(7, "T1", "C1", "100.1")));
        assertThat(journal.facts())
                .containsExactly(
                        new Fact(PrivacyJournalKind.SLACK_MESSAGE_CHANGED, stored("100.1", MessageChange.DELETED)));
        // An answer of Hephaestus is no stored message. Its thread keeps it.
        verify(threadRepository).forgetOwn(7L, "T1", "C1", "100.2");
    }

    @Test
    void shouldEndWhatLookedAtTheThreadOfADeletedMessageAndRecordWhatARestoreRepeats() {
        Instant through = Instant.parse("2026-01-02T00:05:00Z");
        when(history.findStored(7L)).thenReturn(List.of(new StoredTeam(7L, 1L, "T1", null, false)));
        when(monitoredChannelRepository.findConsentAnnouncedAt(7L, "T1", "C1")).thenReturn(Optional.of(INGEST_AFTER));
        when(messageRepository.findIdOf(7L, "T1", "C1", "100.100000")).thenReturn(Optional.of(42L));
        when(threadRepository.lockForMessage(7L, 42L)).thenReturn(Optional.of(11L));
        when(threadRemoval.itemOf(7L, 11L)).thenReturn(Optional.of(900L));
        Instant postedAt = Instant.ofEpochSecond(100).plusMillis(100);
        when(mentors.forgetItems(7L, Set.of(900L), postedAt)).thenReturn(through);

        service.tombstoneMessage(
                new Receiver(7L, 1L),
                "T1",
                "C1",
                new SlackIngestService.Deletion("100.100000", null),
                EventSteps.untracked());

        verifyNoMoreInteractions(mentors);
        assertThat(journal.facts())
                .containsExactly(new Fact(
                        PrivacyJournalKind.SLACK_MESSAGE_CHANGED,
                        with(
                                stored("100.100000", MessageChange.DELETED),
                                Map.of("itemId", 900L, "postedAt", postedAt, "copiesErasedThrough", through))));
    }

    /** The retention removed the thread once, and a later reply made a new one in its place. */
    @Test
    void shouldAlsoEndWhatLookedAtTheThreadBeforeTheRetentionRemovedIt() {
        Instant through = Instant.parse("2026-01-02T00:05:00Z");
        when(history.findStored(7L)).thenReturn(List.of(new StoredTeam(7L, 1L, "T1", null, false)));
        when(monitoredChannelRepository.findConsentAnnouncedAt(7L, "T1", "C1")).thenReturn(Optional.of(INGEST_AFTER));
        when(messageRepository.findIdOf(7L, "T1", "C1", "100.100000")).thenReturn(Optional.of(42L));
        when(threadRemoval.agedItemsOf(7L, "T1", "C1", "99.000000")).thenReturn(List.of(800L));
        when(threadRepository.lockForMessage(7L, 42L)).thenReturn(Optional.of(11L));
        when(threadRemoval.itemOf(7L, 11L)).thenReturn(Optional.of(900L));
        Instant postedAt = Instant.ofEpochSecond(100).plusMillis(100);
        when(mentors.forgetItems(7L, Set.of(800L, 900L), postedAt)).thenReturn(through);

        service.tombstoneMessage(
                new Receiver(7L, 1L),
                "T1",
                "C1",
                new SlackIngestService.Deletion("100.100000", "99.000000"),
                EventSteps.untracked());

        verifyNoMoreInteractions(mentors);
        assertThat(journal.facts())
                .extracting(fact -> fact.refs().get("itemId"))
                .containsExactly(800L, 900L);
        assertThat(journal.facts())
                .allSatisfy(fact -> assertThat(fact.refs())
                        .containsEntry("messageId", 42L)
                        .containsEntry("copiesErasedThrough", through));
    }

    /** An edit ends nothing that a session wrote, and a thread without an item was in no look. */
    @Test
    void shouldEndNothingInTheSessionsForAnEditOrForAThreadWithoutAnItem() {
        when(history.findStored(7L)).thenReturn(List.of(new StoredTeam(7L, 1L, "T1", null, false)));
        when(monitoredChannelRepository.findConsentAnnouncedAt(7L, "T1", "C1")).thenReturn(Optional.of(INGEST_AFTER));
        when(messageRepository.findIdOf(7L, "T1", "C1", "100.1")).thenReturn(Optional.of(42L));
        when(messageRepository.applyEdit(eq(7L), eq("T1"), eq("C1"), eq("100.1"), eq("New words"), any()))
                .thenReturn(1);
        when(threadRepository.lockForMessage(7L, 42L)).thenReturn(Optional.of(11L));
        when(threadRemoval.itemOf(7L, 11L)).thenReturn(Optional.empty());

        service.refreshEdit(
                7L,
                "T1",
                "C1",
                new SlackIngestService.Edit("100.1", null, "U1", "New words", "200.1"),
                EventSteps.untracked());
        service.tombstoneMessage(
                new Receiver(7L, 1L),
                "T1",
                "C1",
                new SlackIngestService.Deletion("100.1", null),
                EventSteps.untracked());

        verifyNoInteractions(mentors);
    }

    @Test
    void eraseChannel_revokesConsentErasesDerivedFeedbackAndDeletesStoredContentPromptly() {
        // Feedback belongs to Work items. The channel stores its own thread IDs.
        when(threadRepository.findIdsByWorkspaceIdAndSlackChannelId(7L, "C1")).thenReturn(List.of(11L, 22L));
        when(threadRemoval.itemIds(7L, List.of(11L, 22L))).thenReturn(List.of(101L, 202L));

        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        Instant erasedAt = Instant.parse("2026-01-02T00:00:00Z");
        Logger logger = (Logger) LoggerFactory.getLogger(SlackChannelErasure.class);
        logger.addAppender(appender);
        try {
            channelErasure().erase(7L, "C1", erasedAt, EventSteps.untracked());
        } finally {
            logger.detachAppender(appender);
        }

        // The erasure log gives recovery its ids and cutoffs.
        assertThat(appender.list)
                .singleElement()
                .satisfies(event -> assertThat(event.getKeyValuePairs())
                        .extracting(pair -> pair.key + "=" + pair.value)
                        .containsExactly(
                                "event.name=slack.channel_erased",
                                "workspace.id=7",
                                "slack.channel.id=C1",
                                "slack.channel.erased_at=" + erasedAt,
                                "slack.channel.copies_erased_through=" + erasedAt,
                                "slack.channel.collected=false"));

        // Consent flip stops future ingestion + drops threads out of the ACTIVE-consent projectors…
        verify(monitoredChannelRepository).revokeConsent(7L, "C1");
        verify(erasure).erase(7L, ThreadEvents.THREAD, List.of(101L, 202L), ItemErasure.Reason.REMOVED_HERE);
        // …and the channel's raw content (messages) + thread aggregates are deleted now, not left for the sweep.
        verify(messageRepository).deleteByWorkspaceIdAndSlackChannelId(7L, "C1");
        verify(threadRemoval).remove(7L, List.of(11L, 22L));
        assertThat(journal.facts())
                .containsExactly(new Fact(
                        PrivacyJournalKind.SLACK_CHANNEL_ERASED,
                        Map.of(
                                "workspaceId",
                                7L,
                                "channelId",
                                new NativeId("C1"),
                                "erasedAt",
                                erasedAt,
                                "copiesErasedThrough",
                                erasedAt,
                                "collected",
                                false)));
    }

    @Test
    void duplicateMessage_doesNotBumpThread() {
        when(consentGate.ingestAllowed(new Receiver(7L, 1L), "T1", "C1")).thenReturn(true);
        when(monitoredChannelRepository.readIngestAfter(7L, "C1")).thenReturn(Optional.of(INGEST_AFTER));
        when(participantConsentGate.ingestionAllowed(7L, "T1", "U1")).thenReturn(true);
        when(identityResolver.displayName(7L, "T1", "U1")).thenReturn(Optional.of("A person"));
        when(participantConsentGate.admitIngestionWrite(eq(7L), eq("T1"), eq("U1"), anyString()))
                .thenReturn(true);
        when(identityResolver.humanAccountId(7L, "T1", "U1", "A person")).thenReturn(Optional.of(42L));
        when(messageRepository.insertIfAbsent(7L, "T1", "C1", "100.1", null, "U1", 42L, "hi"))
                .thenReturn(0);

        service.ingestChannelMessage(
                new Receiver(7L, 1L),
                "T1",
                "C1",
                new SlackIngestService.ChannelMessage("100.1", null, "U1", "hi"),
                EventSteps.untracked());

        // Idempotent retry: the message already existed (0 inserted) → no double thread bookkeeping.
        verify(threadRepository, never()).upsertOnMessage(anyLong(), any(), any(), any(), any(), any());
    }

    /** A fact names a stored message by its ID and its place: an older backup has the message under another ID. */
    private static Map<String, Object> stored(String ts, MessageChange change) {
        return Map.of(
                "workspaceId",
                7L,
                "messageId",
                42L,
                "change",
                change,
                "slackTeamId",
                new NativeId("T1"),
                "channelId",
                new NativeId("C1"),
                "message",
                new NativeId(ts));
    }

    private static Map<String, Object> with(Map<String, Object> refs, Map<String, Object> more) {
        var all = new HashMap<>(refs);
        all.putAll(more);
        return all;
    }
}
