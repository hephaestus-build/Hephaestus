package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.thread;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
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
    private static final String SLACK = "SLACK";

    private final SlackThreadRepository threads;
    private final ItemIndexService items;
    private final GitProviderRegistry providers;
    private final Clock clock;

    /** The item of a stored thread, if the review sweep offered it. */
    public Optional<Long> itemOf(long workspaceId, long threadId) {
        return items.findSource(workspaceId, ThreadEvents.THREAD.value(), threadId)
                .map(ItemRef::itemId);
    }

    /** The items of a thread that {@link #removeAged} deleted. The thread can have come back since, with a new item. */
    public List<Long> agedItemsOf(long workspaceId, String teamId, String channelId, String threadTs) {
        return providers
                .findProviderId(SLACK, SlackConversationIdentityResolver.SLACK_SERVER_URL)
                .map(provider -> items.idsOfNativeSource(
                        workspaceId, ThreadEvents.THREAD.value(), provider, place(teamId, channelId, threadTs)))
                .orElse(List.of());
    }

    public void remove(long workspaceId, List<Long> threadIds) {
        if (threadIds.isEmpty()) return;
        endItems(workspaceId, threadIds);
        threads.deleteByIds(workspaceId, threadIds.toArray(Long[]::new));
    }

    /**
     * As {@link #remove}, for threads whose age is over. An answer can outlive the thread that it repeats, so the item
     * keeps the number of the thread for {@link #agedItemsOf}.
     */
    public void removeAged(long workspaceId, List<Long> threadIds) {
        if (threadIds.isEmpty()) return;
        var ended = endItems(workspaceId, threadIds);
        if (!ended.isEmpty()) {
            var itemOfThread = ended.entrySet().stream()
                    .collect(Collectors.toMap(entry -> entry.getValue().sourceId(), Map.Entry::getKey));
            long provider = providers.resolveProviderId(SLACK, SlackConversationIdentityResolver.SLACK_SERVER_URL);
            threads.findPlaces(workspaceId, itemOfThread.keySet().toArray(Long[]::new))
                    .forEach(thread -> items.keepNativeId(
                            workspaceId,
                            Objects.requireNonNull(itemOfThread.get(thread.getId())),
                            provider,
                            place(thread.getSlackTeamId(), thread.getSlackChannelId(), thread.getSlackThreadTs())));
        }
        threads.deleteByIds(workspaceId, threadIds.toArray(Long[]::new));
    }

    /** Only a thread that the review sweep offered has an item. A removal locks the items before the source rows. */
    private Map<Long, ItemIndexService.Source> endItems(long workspaceId, List<Long> threadIds) {
        Instant at = clock.instant();
        var ended = items.idsOfSources(
                workspaceId,
                threadIds.stream()
                        .map(id -> new ItemIndexService.Source(ThreadEvents.THREAD.value(), id))
                        .toList());
        ended.keySet().stream().sorted().forEach(item -> items.remove(workspaceId, item, at));
        return ended;
    }

    /** Slack names a thread with three texts, and an item keeps one number. It holds no words, person or time. */
    static long place(String teamId, String channelId, String threadTs) {
        String digest = CanonicalDigest.sha256Hex(teamId + "/" + channelId + "/" + threadTs);
        return Long.parseUnsignedLong(digest.substring(0, 16), 16) >>> 1;
    }
}
