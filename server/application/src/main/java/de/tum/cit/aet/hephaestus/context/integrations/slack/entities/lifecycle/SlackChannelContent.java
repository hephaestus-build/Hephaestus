package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle;

import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelMembers;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** What Hephaestus stores of a channel: its messages, its threads, what depends on them, and who is in it. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class SlackChannelContent {
    private final SlackThreadRepository threads;
    private final SlackThreadRemoval threadRemoval;
    private final List<ItemErasure> modules;
    private final SlackMessageRepository messages;
    private final SlackChannelMembers members;

    public Optional<Long> itemOf(long workspaceId, long threadId) {
        return threadRemoval.itemOf(workspaceId, threadId);
    }

    public List<Long> agedItemsOf(long workspaceId, String teamId, String channelId, String threadTs) {
        return threadRemoval.agedItemsOf(workspaceId, teamId, channelId, threadTs);
    }

    /** The threads that {@link #erase} removes, so ask for them before it. */
    public List<Long> itemsOf(long workspaceId, String channelId) {
        return threadRemoval.itemIds(
                workspaceId, threads.findIdsByWorkspaceIdAndSlackChannelId(workspaceId, channelId));
    }

    /** The caller holds the channel and revoked its consent, so nothing stores more of it. */
    public void erase(long workspaceId, String channelId) {
        List<Long> threadIds = threads.findIdsByWorkspaceIdAndSlackChannelId(workspaceId, channelId);
        members.removeAll(workspaceId, channelId);
        var itemIds = threadRemoval.itemIds(workspaceId, threadIds);
        if (!itemIds.isEmpty())
            modules.forEach(
                    module -> module.erase(workspaceId, ThreadEvents.THREAD, itemIds, ItemErasure.Reason.REMOVED_HERE));
        messages.deleteByWorkspaceIdAndSlackChannelId(workspaceId, channelId);
        threadRemoval.remove(workspaceId, threadIds);
    }
}
