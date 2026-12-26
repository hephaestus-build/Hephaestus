package de.tum.cit.aet.hephaestus.reviews.contract;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Facts about stored reviews for a caller that checks who may see them. These reads do not grant access. */
public interface Reviews {
    /**
     * The raw counts of each half-year from the one that starts at {@code from} through the one that starts at
     * {@code through}, over all workspaces, from event time in UTC. Trials, team reviews and private reviews count nowhere. A figure
     * that counts nothing in a half-year has no entry. The counts are not fit to publish: the caller hides small
     * numbers.
     */
    List<Usage> usage(LocalDate from, LocalDate through);

    /**
     * One figure of one half-year. No workspace, person or record is named.
     *
     * @param period the first month of the half-year, such as {@code 2026-04}
     * @param workspaces how many workspaces add to the figure, and 0 for {@link Figure#DISTINCT_PEOPLE}
     * @param largest the largest part that one workspace adds, and 0 for {@link Figure#DISTINCT_PEOPLE}
     */
    record Usage(String period, Figure figure, long workspaces, long total, long largest) {}

    enum Figure {
        /** The practices of each review, counted once for each review. */
        PRACTICE_REVIEWS,
        /** Pull requests with a judged or reused practice, counted in each workspace. */
        REVIEWED_WORK,
        /** People with a result, counted in each workspace. */
        REVIEWED_PEOPLE,
        /** People with a result, counted once each. A person can work in two workspaces. */
        DISTINCT_PEOPLE
    }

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

    /** {@code reason} is the code that a person on staff may see, or null. */
    record ReviewPracticeRow(
            UUID reviewId,
            long practiceId,
            @Nullable Long practiceVersionId,
            String status,
            @Nullable String reason) {}
}
