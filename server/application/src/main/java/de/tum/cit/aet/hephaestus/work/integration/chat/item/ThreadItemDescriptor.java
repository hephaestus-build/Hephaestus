package de.tum.cit.aet.hephaestus.work.integration.chat.item;

import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemEvidence;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemVersionScheme;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.OccasionKind;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ReviewCapabilities;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ReviewLimitation;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.AboutRole;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/** Thread metadata remains available when no chat provider is connected. */
@Component
public class ThreadItemDescriptor implements ItemDescriptor {
    /** The conversation thread source, which holds a thread's record. */
    public static final SourceKind RECORD_SOURCE = new SourceKind("slack.conversation.thread");

    @Override
    public ItemKind kind() {
        return ThreadEvents.THREAD;
    }

    @Override
    public String displayName() {
        return "Conversation thread";
    }

    @Override
    public List<ItemEventDefinition> events() {
        return List.of(new ItemEventDefinition(
                ThreadEvents.SETTLED,
                "Discussion settled",
                Set.of(),
                ItemVersionScheme.CONTENT_DIGEST,
                true,
                true,
                OccasionKind.CONTINUING));
    }

    @Override
    public Set<AboutRole> roles() {
        return Set.of(AboutRole.AUTHOR);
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
    public Set<ItemKind> memberKinds() {
        return Set.of();
    }

    @Override
    public ItemEvidence evidence() {
        // The thread record holds the opening message and its replies.
        return ItemEvidence.record("contracts/items/chat.thread.schema.json", RECORD_SOURCE);
    }

    @Override
    public ReviewCapabilities reviewCapabilities() {
        return new ReviewCapabilities(
                List.of(new ReviewLimitation(
                        "PRIVATE_CONTEXT_NOT_OBSERVED",
                        "The captured thread does not include decisions or context shared outside the conversation.")),
                List.of(),
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of());
    }
}
