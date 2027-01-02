package de.tum.cit.aet.hephaestus.context.integrations.slack.privacy.retention;

import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelLocks;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackThreadRemoval;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Each workspace needs a separate proxy call for REQUIRES_NEW so one rollback cannot stop the sweep.
 * Erase derived content through {@link ItemErasure} before deleting its source thread.
 * Retain whole threads that have any activity after the cutoff.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class SlackRetentionPurger {

    private final SlackMessageRepository slackMessageRepository;
    private final SlackThreadRepository slackThreadRepository;
    private final SlackThreadRemoval threadRemoval;
    private final SlackChannelLocks channelLocks;
    private final ConversationContextLocks context;
    private final List<ItemErasure> modules;
    private final OwnerScope owners;

    /**
     * Prune everything for {@code workspaceId} older than {@code cutoff}, in a fresh transaction that commits (or
     * rolls back) independently of any caller transaction and of the other workspaces in the sweep: erase the
     * derived CONVERSATION feedback/checks of the aged threads, delete the aged {@code slack.message} rows,
     * then drop the aged {@code slack.thread} aggregates.
     *
     * @return the number of {@code slack.message} rows deleted
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public long purgeWorkspaceBefore(long workspaceId, Instant cutoff) {
        // Each module reads and deletes rows that open only inside their workspace.
        owners.ofWorkspaceJob(workspaceId);
        String cutoffTs = SlackTs.ofInstant(cutoff);
        if (!slackThreadRepository.hasAgedThreads(workspaceId, cutoffTs)) return 0;

        // A review request locks the workspace. Ingestion shares the channel until it advances last_ts.
        channelLocks.holdAll(workspaceId);
        List<Long> agedThreadIds = slackThreadRepository.findAgedThreadIds(workspaceId, cutoffTs);

        if (agedThreadIds.isEmpty()) return 0;

        // An opt-out holds messages first. Under this fence it defers its result erasure instead of waiting
        // for the reviews that we hold while we delete the messages.
        context.exclude(List.of(workspaceId));
        var itemIds = threadRemoval.itemIds(workspaceId, agedThreadIds);
        modules.forEach(module -> module.erase(workspaceId, ThreadEvents.THREAD, itemIds, ItemErasure.Reason.TOO_OLD));

        long messagesDeleted = slackMessageRepository.deleteByWorkspaceIdAndThreadIds(workspaceId, agedThreadIds);

        threadRemoval.remove(workspaceId, agedThreadIds);
        return messagesDeleted;
    }
}
