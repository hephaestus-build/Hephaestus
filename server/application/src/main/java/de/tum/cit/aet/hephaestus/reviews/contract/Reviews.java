package de.tum.cit.aet.hephaestus.reviews.contract;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Facts about stored reviews for a caller that checks who may see them. These reads do not grant access. */
public interface Reviews {
    /**
     * The totals of this instance today. Trials, team reviews and private reviews count nowhere. The caller decides
     * whether the totals are fit to publish.
     */
    Usage usage();

    /**
     * @param workspaces workspaces with at least one result
     * @param people people with at least one result, each counted once
     * @param work pieces of work with at least one result
     */
    record Usage(long workspaces, long people, long work) {}

    /**
     * The named reviews of this workspace and the practices of each one, for a research export. The caller names only
     * reviews whose results or feedback it may export. An unknown id and an id of another workspace have no row.
     */
    ForResearch forResearch(long workspaceId, Set<UUID> reviewIds);

    record ForResearch(List<ReviewRow> reviews, List<ReviewPracticeRow> practices) {}

    record ReviewRow(
            UUID id,
            String kind,
            String origin,
            String status,
            Instant orderedAt,
            @Nullable Instant completedAt) {}

    /** {@code reason} is the reason without a private cause, or null. */
    record ReviewPracticeRow(
            UUID reviewId,
            long practiceId,
            @Nullable Long practiceVersionId,
            String status,
            @Nullable String reason) {}
}
