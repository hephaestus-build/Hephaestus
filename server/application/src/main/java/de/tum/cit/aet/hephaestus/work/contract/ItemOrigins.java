package de.tum.cit.aet.hephaestus.work.contract;

import org.jspecify.annotations.Nullable;

/** The kind and tool to record with a new piece of feedback. This read does not grant access. */
public interface ItemOrigins {
    /** Includes removed items. An unknown item or one from another workspace has no origin. */
    @Nullable
    Origin origin(long workspaceId, long itemId);

    record Origin(String kind, @Nullable String tool) {}
}
