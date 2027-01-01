package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * What a list or a link shows of an issue, a change or a review. A review has the number, the title and the merge time of
 * its change, and is deleted with it.
 *
 * @param changeId the change of a review, else null
 * @param title null while only another object told of the work
 * @param hidden whether the tool lets only some readers see it
 * @param erased whether an erasure took the author and their words off the work or off the review
 * @param createdAt for a review the time when it was submitted
 * @param updatedAt null for a review
 * @param revision the last commit of a change, or the commit that was reviewed
 */
public record StoredSource(
        long id,
        ItemKind kind,
        long repositoryId,
        @Nullable Long changeId,
        int number,
        @Nullable String title,
        @Nullable String url,
        boolean draft,
        boolean deleted,
        boolean hidden,
        boolean erased,
        @Nullable Instant createdAt,
        @Nullable Instant updatedAt,
        @Nullable Instant mergedAt,
        @Nullable String revision) {}
