package de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.actions.outbox.AgentActions;
import de.tum.cit.aet.hephaestus.context.actions.outbox.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.context.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.domain.SlackDirectMessageGrants;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelMembers;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackThreadRemoval;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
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
    private SlackThreadRemoval threadRemoval;

    @Mock
    private SlackMonitoredChannelRepository slackMonitoredChannelRepository;

    @Mock
    private SlackChannelMembers members;

    @Mock
    private ConversationContextLocks contextFence;

    @Mock
    private AgentActions actions;

    @Mock
    private StoredEvents events;

    @Mock
    private SlackDirectMessageGrants directMessage;

    @InjectMocks
    private SlackDataEraser eraser;

    @Test
    void eraseWorkspace_dropsAllIngestedContentAndConsent() {
        when(slackThreadRepository.findIdsByWorkspaceId(42L)).thenReturn(List.of(5L));

        eraser.eraseWorkspace(42L);

        verify(events).deleteForDisconnect(42L, IntegrationKind.SLACK);

        // The Slack notices, joins and consent announcements of the workspace.
        verify(actions)
                .eraseKinds(
                        42L,
                        List.of(SlackMessageAdapter.NOTICE, SlackChannelJoinActions.KIND, SlackMessageAdapter.CONSENT));
        // Ingested content.
        verify(slackMessageRepository).deleteByWorkspaceId(42L);
        verify(threadRemoval).remove(42L, List.of(5L));
        // Consent registrations (per-channel) are cleared. Each person's own choice stays.
        verify(slackMonitoredChannelRepository).deleteByWorkspaceId(42L);
        // The people of the workspace's Slack teams.
        verify(members).removeTeams(42L);
        // The personal's intake rows of the workspace, of every account.
        verify(directMessage).deleteByWorkspaceId(42L);
    }

    /**
     * A channel erasure locks its channel row and then the context fence. The workspace erasure locks all channel rows
     * before the fence too, and the fence before the inbox events, so the two take these locks in one order. The actions come last, because an attempt holds the row that it serves and then waits for its
     * action.
     */
    @Test
    void eraseWorkspace_locksTheChannelsThenTheContextFenceAndTheActionsLast() {
        eraser.eraseWorkspace(42L);

        var order = inOrder(slackMonitoredChannelRepository, contextFence, events, actions);
        order.verify(slackMonitoredChannelRepository).lockByWorkspaceId(42L);
        order.verify(contextFence).exclude(List.of(42L));
        order.verify(events).deleteForDisconnect(42L, IntegrationKind.SLACK);
        order.verify(actions).eraseKinds(eq(42L), anyList());
    }

    /** At the end of a connection the results go between the two steps, so the first takes only what comes before them. */
    @Test
    void shouldTakeOnlyTheChannelsBeforeTheContextFence() {
        eraser.hold(REF);

        verify(slackMonitoredChannelRepository).lockByWorkspaceId(42L);
        verifyNoInteractions(actions, contextFence, events, slackMessageRepository, slackThreadRepository);
    }

    @Test
    void shouldEraseTheRowsUnderTheFenceThatConnectionsHolds() {
        when(slackThreadRepository.findIdsByWorkspaceId(42L)).thenReturn(List.of(5L));

        eraser.erase(REF);

        verify(slackMessageRepository).deleteByWorkspaceId(42L);
        verify(threadRemoval).remove(42L, List.of(5L));
        verify(slackMonitoredChannelRepository).deleteByWorkspaceId(42L);
        verify(contextFence, never()).exclude(any());
        verify(actions).eraseKinds(eq(42L), anyList());
    }

    @Test
    void shouldEraseNothingWithoutTheContextFence() {
        doThrow(new IllegalStateException()).when(contextFence).requireExcluded(42L);

        assertThatThrownBy(() -> eraser.erase(REF)).isInstanceOf(IllegalStateException.class);

        verifyNoInteractions(actions, events, slackMessageRepository, slackThreadRepository);
    }
}
