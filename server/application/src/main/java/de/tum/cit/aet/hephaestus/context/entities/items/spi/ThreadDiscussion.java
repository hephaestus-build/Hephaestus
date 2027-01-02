package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations.Access;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** A participant's admitted discussion. Missing turns never stand for a decision or a lack of replies. */
public interface ThreadDiscussion extends SourceOperationManifest.Reader {
    boolean supports(ItemRef item);

    /** Live personal detail only. No current facts accompany a pinned excerpt. */
    Optional<Discussion> current(long workspaceId, long accountId, ItemRef item);

    Optional<Discussion> open(Access access, ItemSnapshot pinned);

    record Discussion(String threadTs, List<Message> messages, boolean partial) {
        public Discussion {
            messages = List.copyOf(messages);
        }
    }

    record Message(
            String ts,
            Instant sentAt,
            boolean reply,
            boolean edited,
            String author,
            String text,
            @Nullable Details details,
            @Nullable String authorName,
            @Nullable String url) {}

    /** Only observed values are shown. An empty collection makes no claim about the absence of other facts. */
    record Details(Instant observedAt, Map<String, Integer> reactions, List<Attachment> files) {
        public Details {
            reactions = Map.copyOf(reactions);
            files = List.copyOf(files);
        }
    }

    record Attachment(String type, long bytes, @Nullable String name) {}
}
