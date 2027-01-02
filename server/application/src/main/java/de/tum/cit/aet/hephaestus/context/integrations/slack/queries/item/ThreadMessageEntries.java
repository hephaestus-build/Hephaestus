package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item;

import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** The messages of a Slack thread. An edit keeps the message, and a deletion removes it. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
class ThreadMessageEntries implements DiscussionEntries {
    private final SlackMessageRepository messages;
    private final SlackThreadRepository threads;

    @Override
    public Set<ItemKind> kinds() {
        return Set.of(ThreadEvents.THREAD);
    }

    @Override
    public Set<Entry> present(ItemRef item, Set<Entry> requested) {
        var thread = threads.threadId(item);
        var ids = requested.stream()
                .filter(entry -> entry.kind() == Kind.MESSAGE)
                .map(Entry::id)
                .collect(Collectors.toSet());
        if (thread == null || ids.isEmpty()) return Set.of();
        return messages.findPresentInThread(item.workspaceId(), thread, ids).stream()
                .map(id -> new Entry(Kind.MESSAGE, id))
                .collect(Collectors.toUnmodifiableSet());
    }
}
