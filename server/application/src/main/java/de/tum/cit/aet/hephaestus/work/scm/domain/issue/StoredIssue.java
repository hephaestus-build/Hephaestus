package de.tum.cit.aet.hephaestus.work.scm.domain.issue;

import org.jspecify.annotations.Nullable;

/**
 * A stored issue that holds its number.
 *
 * @param nativeId the ID of the issue in its tool
 * @param authorNativeId the ID of its author in the tool, null if the author is not known
 * @param type the name of its type in the tool, null if the type is not known
 */
public record StoredIssue(
        long id,
        long nativeId,
        int number,
        @Nullable Long authorNativeId,
        @Nullable String type) {}
