package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.context.actions.outbox.AgentActions;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.context.evidence.ConversationCopies;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentEvent;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelLocks;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelMembers;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.identity.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackChannelContent;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackChannelErasure;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackLooks;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackPersonErasureService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackThreadRemoval;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.test.util.ReflectionTestUtils;

/** What a session wrote after a look at a channel ends with the channel and with the messages of a person. */
@Tag("unit")
class SlackSessionCopiesTest extends BaseUnitTest {
    private static final Instant ACTIVE = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant ERASED = Instant.parse("2026-02-01T00:00:00Z");
    private static final Instant THROUGH = ERASED.plus(Duration.ofMinutes(5));

    @Mock
    private SlackChannelLocks locks;

    @Mock
    private StoredEvents storedEvents;

    @Mock
    private SlackThreadRepository threads;

    @Mock
    private SlackThreadRemoval threadRemoval;

    @Mock
    private SlackMonitoredChannelRepository channels;

    @Mock
    private SlackChannelConsentEventRepository consentEvents;

    @Mock
    private SlackMessageRepository messages;

    @Mock
    private SlackChannelMembers members;

    @Mock
    private ConversationContextLocks fence;

    @Mock
    private ConversationCopies mentors;

    @Mock
    private AgentActions actions;

    @Mock
    private GitProviderRegistry providers;

    @Mock
    private SlackConversationIdentityResolver identities;

    private Map<String, ?> recorded = Map.of();

    private SlackChannelErasure channelErasure;

    @BeforeEach
    void setUp() {
        channelErasure = new SlackChannelErasure(
                locks,
                storedEvents,
                channels,
                consentEvents,
                new SlackChannelContent(threads, threadRemoval, List.of(), messages, members),
                fence,
                mentors,
                event -> {},
                (kind, refs) -> {
                    assertThat(kind).isEqualTo(PrivacyJournalKind.SLACK_CHANNEL_ERASED);
                    recorded = refs;
                });
    }

    private void history(SlackChannelConsentEvent... events) {
        when(consentEvents.findByWorkspaceIdAndSlackChannelIdOrderByCreatedAtAscIdAsc(7L, "C1"))
                .thenReturn(List.of(events));
    }

    private static SlackChannelConsentEvent event(ConsentState state, Instant at) {
        var event = new SlackChannelConsentEvent(7L, "C1", null, state, null, null);
        ReflectionTestUtils.setField(event, "createdAt", at);
        return event;
    }

    @Test
    void shouldRecordTheEndOfTheLooksThatAChannelErasureEnds() {
        history(event(ConsentState.PENDING, ACTIVE.minusSeconds(60)), event(ConsentState.ACTIVE, ACTIVE));
        when(threads.findIdsByWorkspaceIdAndSlackChannelId(7L, "C1")).thenReturn(List.of(3L));
        when(threadRemoval.itemIds(7L, List.of(3L))).thenReturn(List.of(5L));
        when(mentors.forgetLooks(7L, ACTIVE, Map.of(5L, ACTIVE))).thenReturn(THROUGH);

        channelErasure.erase(7L, "C1", ERASED, EventSteps.untracked());

        assertThat(recorded.get("copiesErasedThrough")).isEqualTo(THROUGH);
    }

    @Test
    void shouldEndNoLookForAChannelThatCollectedNothing() {
        history(event(ConsentState.PENDING, ACTIVE));

        channelErasure.erase(7L, "C1", ERASED, EventSteps.untracked());
        channelErasure.replay(7L, "C1", ERASED, ERASED, false);

        assertThat(recorded.get("copiesErasedThrough")).isEqualTo(ERASED);
        verifyNoInteractions(mentors);
    }

    /** The recorded cutoff is later than the erasure, so a new period can start before it. */
    @Test
    void shouldRepeatTheEndedPeriodWhenTheChannelWasRegisteredAgainBeforeTheCutoff() {
        history(
                event(ConsentState.ACTIVE, ACTIVE),
                event(ConsentState.PENDING, ERASED.plusSeconds(60)),
                event(ConsentState.ACTIVE, ERASED.plusSeconds(120)));

        channelErasure.replay(7L, "C1", ERASED, THROUGH, true);

        verify(mentors).forgetLooks(7L, ACTIVE, THROUGH, Map.of());
    }

    /** Slack's deletion time can precede an activation that Hephaestus recorded before the event arrived. */
    @Test
    void shouldEndTheLooksOfAnActivationAfterSlackDeletedTheChannelAndRepeatThemAfterARestore() {
        Instant activated = ERASED.plusSeconds(60);
        history(event(ConsentState.PENDING, ACTIVE), event(ConsentState.ACTIVE, activated));
        when(mentors.forgetLooks(7L, activated, Map.of())).thenReturn(THROUGH);

        channelErasure.erase(7L, "C1", ERASED, EventSteps.untracked());
        verify(mentors).forgetLooks(7L, activated, Map.of());
        channelErasure.replay(
                7L,
                "C1",
                (Instant) Objects.requireNonNull(recorded.get("erasedAt")),
                (Instant) Objects.requireNonNull(recorded.get("copiesErasedThrough")),
                (Boolean) recorded.get("collected"));

        verify(mentors).forgetLooks(7L, activated, THROUGH, Map.of());
    }

    /** An entry without the decision has only the erasure time as a safe cutoff. */
    @Test
    void shouldEndOnlyTheLooksUpToTheErasureWhenTheEntryDoesNotSayWhetherTheChannelWasCollected() {
        history(event(ConsentState.ACTIVE, ACTIVE));
        channelErasure.replay(7L, "C1", ERASED, ERASED, null);
        verify(mentors).forgetLooks(7L, ACTIVE, ERASED, Map.of());

        history(event(ConsentState.PENDING, ACTIVE), event(ConsentState.ACTIVE, ERASED.plusSeconds(60)));
        channelErasure.replay(7L, "C1", ERASED, ERASED, null);
        verifyNoMoreInteractions(mentors);
    }

    @Test
    void shouldEndTheLooksWhenAPersonWithdrawsMessagesThatWereStored() {
        when(messages.deleteByWorkspaceIdAndSlackTeamIdAndAuthorSlackUserId(7L, "T1", "U1"))
                .thenReturn(2);
        when(consentEvents.findFirstActiveTime(7L)).thenReturn(Optional.of(ACTIVE));
        var thread = mock(SlackMessageRepository.Written.class);
        when(thread.getItemId()).thenReturn(5L);
        when(thread.getFirstTs()).thenReturn("1795680900.000000");
        when(messages.findThreadsWrittenIn(7L, "T1", "U1", null)).thenReturn(List.of(thread));

        personErasure().erasePerson(7L, "T1", null, "U1");

        var order = inOrder(messages, mentors);
        order.verify(messages).findThreadsWrittenIn(7L, "T1", "U1", null);
        order.verify(messages).deleteByWorkspaceIdAndSlackTeamIdAndAuthorSlackUserId(7L, "T1", "U1");
        order.verify(mentors).forgetLooks(7L, ACTIVE, Map.of(5L, Instant.ofEpochSecond(1795680900)));
    }

    /** The answers of everybody else stay when the person had nothing here that a look could show. */
    @Test
    void shouldEndNoLookWhenThePersonHadNoStoredMessage() {
        personErasure().erasePerson(7L, "T1", null, "U1");

        verify(messages).deleteByWorkspaceIdAndSlackTeamIdAndAuthorSlackUserId(anyLong(), any(), any());
        verifyNoInteractions(mentors);
    }

    private SlackPersonErasureService personErasure() {
        return new SlackPersonErasureService(
                messages,
                threads,
                (workspace, account, identity) -> 0,
                actions,
                providers,
                fence,
                event -> {},
                identities,
                new SlackLooks(consentEvents, mentors, messages),
                mock(OwnerScope.class));
    }
}
