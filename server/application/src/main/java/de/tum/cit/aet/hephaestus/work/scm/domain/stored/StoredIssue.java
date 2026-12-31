package de.tum.cit.aet.hephaestus.work.scm.domain.stored;

import org.jspecify.annotations.Nullable;

/**
 * @param stateReason {@code COMPLETED}, {@code DUPLICATE}, {@code NOT_PLANNED} or {@code REOPENED}
 * @param children null when neither the tool nor the stored children give a count
 * @param parentId the issue that this one is a part of
 */
public record StoredIssue(
        StoredWork work,
        @Nullable String stateReason,
        @Nullable String type,
        boolean locked,
        @Nullable Children children,
        @Nullable Long parentId) {

    /** @param source {@code provider} for a count that the tool gave, {@code children} for a count of stored children */
    public record Children(long total, long completed, String source) {}
}
