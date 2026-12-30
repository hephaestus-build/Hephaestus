package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.contract.OpenableItems;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * The work that the messages of a conversation link to, for the web view. A link keeps its words. It names its item only
 * while the reader may open that item in its tool.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ConversationWorkLinks {
    private static final Logger log = LoggerFactory.getLogger(ConversationWorkLinks.class);

    private final OpenableItems work;

    /** Asks the tools of the items, so the caller holds no transaction. */
    public List<ConversationEntryDTO> forReader(long workspaceId, long accountId, List<ConversationEntryDTO> entries) {
        var open = open(workspaceId, accountId, items(entries));
        return entries.stream().map(entry -> withOpen(entry, open)).toList();
    }

    /** Which of the items the reader may open now. Asks their tools, so the caller holds no transaction. */
    public Set<Long> open(long workspaceId, long accountId, Set<Long> items) {
        return items.isEmpty()
                ? Set.of()
                : work.open(workspaceId, accountId, items).items();
    }

    /** As {@link #open}, on {@code tools}, for a thread that must not wait for them. A failed check opens nothing. */
    public void openOn(Executor tools, long workspaceId, long accountId, Set<Long> items, Consumer<Set<Long>> answer) {
        tools.execute(() -> {
            Set<Long> open;
            try {
                open = open(workspaceId, accountId, items);
            } catch (RuntimeException failure) {
                log.warn(
                        "Could not check the work that a Hephaestus message links to ({})",
                        failure.getClass().getSimpleName());
                open = Set.of();
            }
            answer.accept(open);
        });
    }

    /** The items that the messages link to. */
    public static Set<Long> items(Collection<ConversationEntryDTO> entries) {
        return entries.stream()
                .flatMap(entry -> entry.links().stream())
                .map(ConversationLinkDTO::itemId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    /** The message with only the items in {@code open}. */
    public static ConversationEntryDTO withOpen(ConversationEntryDTO entry, Set<Long> open) {
        if (open.containsAll(items(List.of(entry)))) return entry;
        return entry.withLinks(entry.links().stream()
                .map(link -> link.itemId() == null || open.contains(link.itemId()) ? link : link.withoutItem())
                .toList());
    }
}
