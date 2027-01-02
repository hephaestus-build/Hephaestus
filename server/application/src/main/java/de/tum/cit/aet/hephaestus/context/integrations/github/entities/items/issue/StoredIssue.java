package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * A stored issue.
 *
 * @param nativeId its ID in GitHub, null if GitHub did not send it yet
 * @param authorNativeId the ID of its author in the tool, null if the author is not known
 * @param type the name of its type in the tool, null if the type is not known
 * @param writtenAt when Hephaestus last stored it from an event or a sync, null if that is not known
 */
public record StoredIssue(
        long id,
        @Nullable Long nativeId,
        int number,
        @Nullable Long authorNativeId,
        @Nullable String type,
        @Nullable Instant writtenAt) {}
