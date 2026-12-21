package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.trend.WorkResolution.Work;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackMode;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackPlaces;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

public record ResultView(
        ResultFacts result,
        PracticeFacts practice,
        @Nullable PracticeVersionFacts version,
        Review review,
        ItemRefDTO item,
        SourceFreshness freshness,
        @Nullable FeedbackMode sealedFeedbackMode) {

    /** The work this result judged, at the time the result was recorded. */
    public Work work() {
        return new Work(
                new ItemKind(item.kind()), result.itemId(), result.reviewId(), result.id(), result.recordedAt());
    }

    /** Whether the work still reads as it did when the result was captured. Read on first use, not with the view. */
    public Freshness sourceFreshness() {
        return freshness.of(result);
    }

    /** Whether the work still reads as the capture read it, which a quote of the result needs. */
    public boolean hasCurrentSources() {
        return sourceFreshness().currentness() == Currentness.CURRENT;
    }

    /**
     * Whether the result counts toward standing and growth. Off and On request seals never count; until a person can
     * ask, no standing shows an On request result (ADR 0137 decisions 5 and 7). A result admitted before modes were
     * sealed has none and counts.
     */
    public boolean countsForGrowth() {
        return sealedFeedbackMode == null
                || FeedbackPlaces.of(sealedFeedbackMode).countsForGrowth();
    }

    public ResultView {
        long workspaceId = result.workspaceId();
        if (practice.workspaceId() != workspaceId
                || review.getWorkspaceId() != workspaceId
                || review.getId().compareTo(result.reviewId()) != 0
                || !Long.toString(result.itemId()).equals(item.id())
                || result.practiceId() != practice.id()
                || (version != null
                        && (version.workspaceId() != workspaceId
                                || version.practiceId() != practice.id()
                                || !Objects.equals(version.id(), result.practiceVersionId())))) {
            throw new IllegalArgumentException("Result view crosses its stored identity or workspace");
        }
    }
}
