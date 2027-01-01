package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * A stored issue, or a pull request, that holds its number.
 *
 * @param nativeId its ID in the tool
 * @param authorNativeId the ID of its author in the tool, null if the author is not known
 * @param type the name of its type in the tool, null if the type is not known
 * @param writtenAt when Hephaestus last stored it from an event or a sync, null if that is not known
 */
public record StoredIssue(
        long id,
        long nativeId,
        int number,
        @Nullable Long authorNativeId,
        @Nullable String type,
        @Nullable Instant writtenAt) {}
