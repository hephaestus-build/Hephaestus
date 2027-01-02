package de.tum.cit.aet.hephaestus.context.entities.items.chat.item;

import de.tum.cit.aet.hephaestus.context.entities.items.ReviewPart;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEvidence;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewCapabilities;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewLimitation;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/** Thread metadata remains available when no chat provider is connected. */
@Component
public class ThreadItemDescriptor implements ItemDescriptor {
    /** The conversation thread source, which holds a thread's record. */
    public static final SourceKind RECORD_SOURCE = new SourceKind("slack.conversation.thread");

    static final SourceKind FILES = new SourceKind("slack.conversation.files");

    /** The limitation of a thread whose stored messages are not all of it. */
    public static final String THREAD_NOT_STORED_WHOLE = "THREAD_NOT_STORED_WHOLE";

    @Override
    public ItemKind kind() {
        return ThreadEvents.THREAD;
    }

    @Override
    public Set<CopyCapability> copyCapabilities() {
        return Set.of(CopyCapability.CONVERSATION, CopyCapability.PRACTICE_PAGE);
    }

    @Override
    public boolean reviewable() {
        return true;
    }

    @Override
    public ItemEvidence evidence() {
        // The thread record holds the opening message and its replies.
        return new ItemEvidence(
                "contracts/items/chat.thread.schema.json",
                RECORD_SOURCE,
                Set.of(),
                Set.of(),
                Map.of(RECORD_SOURCE, THREAD_NOT_STORED_WHOLE));
    }

    @Override
    public ReviewCapabilities reviewCapabilities() {
        return new ReviewCapabilities(
                List.of(new ReviewLimitation(
                        "PRIVATE_CONTEXT_NOT_OBSERVED",
                        "The captured thread does not include decisions or context shared outside the conversation.")),
                List.of(),
                Set.of(),
                Set.of());
    }

    @Override
    public List<ReviewPart> reviewParts() {
        return List.of(
                new ReviewPart(RECORD_SOURCE, "comment", "Slack thread", true),
                new ReviewPart(FILES, "attachment", "Shared files", false));
    }
}
