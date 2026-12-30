package de.tum.cit.aet.hephaestus.work.chat.item;

import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Access;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.SourceOperationManifest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** A participant's admitted discussion. Missing turns never stand for a decision or a lack of replies. */
public interface ThreadDiscussion extends SourceOperationManifest.Reader {
    Optional<Discussion> open(Access access, ItemSnapshot pinned);

    record Discussion(String threadTs, List<Message> messages, boolean partial) {
        public Discussion {
            messages = List.copyOf(messages);
        }
    }

    record Message(String ts, Instant sentAt, boolean reply, boolean edited, String author, String text) {}
}
