package de.tum.cit.aet.hephaestus.context.entities.items.contract;

import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** The kind and tool to record with a new piece of feedback. This read does not grant access. */
public interface ItemOrigins {
    /** Includes removed items. An unknown item or one from another workspace has no origin. */
    @Nullable
    Origin origin(long workspaceId, long itemId);

    record Origin(String kind, @Nullable String tool) {}

    /** Names and source facts for items that the caller has already admitted. */
    interface References {
        /** What the tool calls this kind of item. */
        Name name(String kind);

        /** Empty unless exactly one tool accepts submissions of this kind. */
        Optional<Submission> submission(String kind);
    }

    record Name(String one, String many) {}

    record Submission(String sourceKey, String tool, String toolName, Name name) {}
}
