package de.tum.cit.aet.hephaestus.mentor.slack.retention;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextFence;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackPersonalContextGrantRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorWorkspaceErasure;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;

@Tag("unit")
class SlackDataEraserTest extends BaseUnitTest {

    private static final WorkspaceConnectionRef REF = new WorkspaceConnectionRef(IntegrationKind.SLACK, 42L, "T1", 7L);

    @Mock
    private SlackMessageRepository slackMessageRepository;

    @Mock
    private SlackThreadRepository slackThreadRepository;

    @Mock
    private SlackMonitoredChannelRepository slackMonitoredChannelRepository;

    @Mock
    private SlackChannelConsentEventRepository consentEvents;

    @Mock
    private ConversationEntryService conversationEntries;

    @Mock
    private ConversationService conversations;

    @Mock
    private ConversationContextFence contextFence;

    @Mock
    private AgentActions actions;

    @Mock
    private StoredEvents events;

    @Mock
    private MentorWorkspaceErasure mentorRows;

    @Mock
    private SlackPersonalContextGrantRepository personalContext;

    @InjectMocks
    private SlackDataEraser eraser;

    @Test
    void eraseWorkspace_dropsAllIngestedContentAndConsent() {
        Instant firstRead = Instant.parse("2026-01-01T00:00:00Z");
        when(consentEvents.findFirstActiveTime(42L)).thenReturn(Optional.of(firstRead));

        eraser.eraseWorkspace(42L);

        verify(events).deleteQueuedAndHandledByHeader(42L, IntegrationKind.SLACK, ProviderEvent.PRODUCER, "MENTOR");

        // The Slack notices, joins and consent announcements of the workspace.
        verify(actions)
                .eraseKinds(
                        42L,
                        List.of(
                                ActionKind.SLACK_NOTICE,
                                ActionKind.SLACK_JOIN,
                                ActionKind.SLACK_CONSENT,
                                ActionKind.MENTOR_EFFECT));
        // Ingested content.
        verify(slackMessageRepository).deleteByWorkspaceId(42L);
        verify(slackThreadRepository).deleteByWorkspaceId(42L);
        // Consent registrations (per-channel) are cleared. Each person's own choice stays.
        verify(slackMonitoredChannelRepository).deleteByWorkspaceId(42L);
        // Every Hephaestus entry written in Slack, and the Slack DM identities of Hephaestus conversations.
        verify(conversationEntries).redactSlackEntries(42L);
        verify(conversationEntries).redactCopyingToolResults(42L, null, firstRead);
        verify(conversations).clearSlackIdentities(42L);
        // The mentor's intake rows of the workspace, of every account.
        verify(mentorRows).eraseSlackRows(42L);
        verify(personalContext).deleteByWorkspaceId(42L);
    }

    /**
     * A channel erasure locks its channel row and then the context fence. The workspace erasure locks all channel rows
     * before the fence too, and the fence before the inbox events and the first conversation row, so the two take these
     * locks in one order. The actions come last, because an attempt holds the row that it serves and then waits for its
     * action.
     */
    @Test
    void eraseWorkspace_locksTheChannelsThenTheContextFenceThenTheConversationsAndTheActionsLast() {
        eraser.eraseWorkspace(42L);

        var order = inOrder(slackMonitoredChannelRepository, contextFence, events, conversationEntries, actions);
        order.verify(slackMonitoredChannelRepository).lockByWorkspaceId(42L);
        order.verify(contextFence).exclude(List.of(42L));
        order.verify(events)
                .deleteQueuedAndHandledByHeader(42L, IntegrationKind.SLACK, ProviderEvent.PRODUCER, "MENTOR");
        order.verify(conversationEntries).redactSlackEntries(42L);
        order.verify(actions).eraseKinds(eq(42L), anyList());
    }

    /** At the end of a connection the results go between the two steps, so the first takes only what comes before them. */
    @Test
    void shouldTakeOnlyTheChannelsBeforeTheContextFence() {
        eraser.hold(REF);

        verify(slackMonitoredChannelRepository).lockByWorkspaceId(42L);
        verifyNoInteractions(
                actions, contextFence, events, conversationEntries, slackMessageRepository, slackThreadRepository);
    }

    @Test
    void shouldEraseTheRowsUnderTheFenceThatConnectionsHolds() {
        when(contextFence.heldExclusively(42L)).thenReturn(true);

        eraser.erase(REF);

        verify(slackMessageRepository).deleteByWorkspaceId(42L);
        verify(slackThreadRepository).deleteByWorkspaceId(42L);
        verify(slackMonitoredChannelRepository).deleteByWorkspaceId(42L);
        verify(contextFence, never()).exclude(any());
        verify(actions).eraseKinds(eq(42L), anyList());
    }

    @Test
    void shouldEraseNothingWithoutTheContextFence() {
        assertThatThrownBy(() -> eraser.erase(REF)).isInstanceOf(IllegalStateException.class);

        verifyNoInteractions(
                actions, events, conversationEntries, slackMessageRepository, slackThreadRepository);
    }
}
