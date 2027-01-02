package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.retention;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.action.AgentActions;
import de.tum.cit.aet.hephaestus.context.commands.action.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.context.connections.connection.ErasureProgress;
import de.tum.cit.aet.hephaestus.context.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationContextFence;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.channel.SlackChannelJoinActions;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackDirectMessageGrants;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.thread.SlackThreadRemoval;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Erases the Slack rows of a workspace, in the caller's transaction: at the end of its Slack connection and at its
 * purge. The Hephaestus messages written in Slack are erased and the Slack DM identities of Hephaestus conversations
 * are forgotten; the conversations stay. Reviews erases the results derived from the messages.
 */
@Slf4j
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SlackDataEraser implements ConnectionDataErasure {

    private final SlackMessageRepository slackMessageRepository;
    private final SlackThreadRepository slackThreadRepository;
    private final SlackThreadRemoval threadRemoval;
    private final SlackMonitoredChannelRepository slackMonitoredChannelRepository;
    private final ConversationContextFence contextFence;
    private final AgentActions actions;
    private final StoredEvents events;
    private final SlackDirectMessageGrants directMessage;

    @Override
    public boolean covers(IntegrationKind kind) {
        return IntegrationKind.SLACK.equals(kind);
    }

    @Override
    public Rows rows() {
        return Rows.SOURCE;
    }

    @Override
    public Set<Erased> erases(IntegrationKind kind) {
        return Set.of(Erased.MESSAGES, Erased.CHANNELS, Erased.CONTEXT_PERMISSIONS);
    }

    @Override
    public Set<Kept> keeps(IntegrationKind kind) {
        return Set.of(Kept.MESSAGE_CHOICES, Kept.CHANNEL_HISTORY);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void hold(WorkspaceConnectionRef ref) {
        holdWorkspace(ref.workspaceId());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public ErasureProgress erase(WorkspaceConnectionRef ref) {
        if (!contextFence.heldExclusively(ref.workspaceId()))
            throw new IllegalStateException(
                    "The Slack rows of workspace " + ref.workspaceId() + " go only under its context fence");
        eraseRows(ref.workspaceId());
        log.info("slack.audit: erase — cleared ingested Slack content and consent for workspace={}", ref.workspaceId());
        return ErasureProgress.DONE;
    }

    /** For the workspace purge. Idempotent: an already-erased (or never-populated) workspace deletes 0 rows. */
    @Transactional
    public void eraseWorkspace(long workspaceId) {
        holdWorkspace(workspaceId);
        contextFence.exclude(List.of(workspaceId));
        eraseRows(workspaceId);
    }

    /** A channel erasure locks its channel row, then the fence, then its events: this erasure keeps that order. */
    private void holdWorkspace(long workspaceId) {
        slackMonitoredChannelRepository.lockByWorkspaceId(workspaceId);
    }

    private void eraseRows(long workspaceId) {
        events.deleteForDisconnect(workspaceId, IntegrationKind.SLACK);
        slackMessageRepository.deleteByWorkspaceId(workspaceId);
        threadRemoval.remove(workspaceId, slackThreadRepository.findIdsByWorkspaceId(workspaceId));
        slackMonitoredChannelRepository.deleteByWorkspaceId(workspaceId);
        // A person's choice about their channel messages stays until the workspace is purged: after a reconnect, a
        // channel's history is read again.
        // A reconnect starts without any grant: its owner chooses again.
        var _ = directMessage.deleteByWorkspaceId(workspaceId);
        // Last: an attempt holds the row that it serves and then waits for its action.
        actions.eraseKinds(
                workspaceId,
                List.of(SlackMessageAdapter.NOTICE, SlackChannelJoinActions.KIND, SlackMessageAdapter.CONSENT));
    }
}
