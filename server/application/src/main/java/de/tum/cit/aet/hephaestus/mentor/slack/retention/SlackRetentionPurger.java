package de.tum.cit.aet.hephaestus.mentor.slack.retention;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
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
public class SlackRetentionPurger {

    private final SlackMessageRepository slackMessageRepository;
    private final SlackThreadRepository slackThreadRepository;
    private final WorkspaceLocks workspaces;
    private final SlackMonitoredChannelRepository channels;
    private final ConversationContextLocks context;
    private final List<ItemErasure> modules;

    /**
     * Prune everything for {@code workspaceId} older than {@code cutoff}, in a fresh transaction that commits (or
     * rolls back) independently of any caller transaction and of the other workspaces in the sweep: erase the
     * derived CONVERSATION feedback/results of the aged threads, delete the aged {@code slack_message} rows,
     * then drop the aged {@code slack_thread} aggregates.
     *
     * @return the number of {@code slack_message} rows deleted
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public long purgeWorkspaceBefore(long workspaceId, Instant cutoff) {
        String cutoffTs = SlackTs.ofInstant(cutoff);
        if (!slackThreadRepository.existsByWorkspaceIdAndLastTsLessThan(workspaceId, cutoffTs)) return 0;

        // A review request locks the workspace. Ingestion shares the channel until it advances last_ts.
        workspaces.holdForErasure(List.of(workspaceId));
        channels.lockByWorkspaceId(workspaceId);
        List<Long> agedThreadIds = slackThreadRepository.findAgedThreadIds(workspaceId, cutoffTs);

        if (agedThreadIds.isEmpty()) return 0;

        // An opt-out holds messages first. Under this fence it defers its result erasure instead of waiting
        // for the reviews that we hold while we delete the messages.
        context.exclude(List.of(workspaceId));
        modules.forEach(
                module -> module.erase(workspaceId, ThreadEvents.THREAD, agedThreadIds, ItemErasure.Reason.TOO_OLD));

        long messagesDeleted = slackMessageRepository.deleteByWorkspaceIdAndThreadIds(workspaceId, agedThreadIds);

        slackThreadRepository.deleteByWorkspaceIdAndIdIn(workspaceId, agedThreadIds);
        return messagesDeleted;
    }
}
