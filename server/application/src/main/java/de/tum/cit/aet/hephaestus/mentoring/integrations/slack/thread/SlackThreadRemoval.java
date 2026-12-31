package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.thread;

import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Deletes stored Slack threads and ends their items in the same transaction. The caller holds the channels of the threads
 * and erased what depends on them. The reviews, the results and the feedback that remain keep their own retention.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class SlackThreadRemoval {
    private final SlackThreadRepository threads;
    private final ItemIndexService items;
    private final Clock clock;

    /** The item of a stored thread, if the review sweep offered it. */
    public Optional<Long> itemOf(long workspaceId, long threadId) {
        return items.findSource(workspaceId, ThreadEvents.THREAD.value(), threadId)
                .map(ItemRef::itemId);
    }

    public void remove(long workspaceId, List<Long> threadIds) {
        if (threadIds.isEmpty()) return;
        Instant at = clock.instant();
        // Only a thread that the review sweep offered has an item. A removal locks the items before the source rows.
        items
                .idsOfSources(
                        workspaceId,
                        threadIds.stream()
                                .map(id -> new ItemIndexService.Source(ThreadEvents.THREAD.value(), id))
                                .toList())
                .keySet()
                .stream()
                .sorted()
                .forEach(item -> items.remove(workspaceId, item, at));
        threads.deleteByIds(workspaceId, threadIds.toArray(Long[]::new));
    }
}
