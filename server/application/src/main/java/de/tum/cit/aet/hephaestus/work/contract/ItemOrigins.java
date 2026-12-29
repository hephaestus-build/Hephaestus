package de.tum.cit.aet.hephaestus.work.contract;

import java.util.Set;
import org.jspecify.annotations.Nullable;

/** The kinds and tools that identify the source of feedback. These facts do not grant access. */
public interface ItemOrigins {
    /** Includes removed items. An unknown item or one from another workspace has no origin. */
    @Nullable
    Origin origin(long workspaceId, long itemId);

    /** Kinds whose source ids identify work in the activity timeline. */
    Set<String> activityKinds();

    record Origin(String kind, @Nullable String tool) {}
}
