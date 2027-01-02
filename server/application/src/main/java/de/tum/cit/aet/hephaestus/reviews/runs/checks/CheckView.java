package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackPlaces;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.reviews.checks.Freshness;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "check", propagate = false)
public record CheckView(
        CheckFacts check,
        PracticeFacts practice,
        @Nullable PracticeVersionFacts version,
        Review review,
        ItemRefDTO item,
        SourceFreshness freshness,
        @Nullable FeedbackMode sealedFeedbackMode) {

    /** Whether the work still reads as it did when the check was captured. Read on first use, not with the view. */
    public Freshness sourceFreshness() {
        return freshness.of(check);
    }

    /** Whether the work still reads as the capture read it, which a quote of the check needs. */
    public boolean hasCurrentSources() {
        return sourceFreshness().currentness() == Currentness.CURRENT;
    }

    /**
     * Whether the check counts toward standing and growth. Off and On request seals never count; until a person can
     * ask, no standing shows an On request check (ADR 0137 decisions 5 and 7). A check admitted before modes were
     * sealed has none and counts.
     */
    public boolean countsForGrowth() {
        return sealedFeedbackMode == null
                || FeedbackPlaces.of(sealedFeedbackMode).countsForGrowth();
    }

    public CheckView {
        long workspaceId = check.workspaceId();
        if (practice.workspaceId() != workspaceId
                || review.getWorkspaceId() != workspaceId
                || review.getId().compareTo(check.reviewId()) != 0
                || !Long.toString(check.itemId()).equals(item.id())
                || check.practiceId() != practice.id()
                || (version != null
                        && (version.workspaceId() != workspaceId
                                || version.practiceId() != practice.id()
                                || !Objects.equals(version.id(), check.practiceVersionId())))) {
            throw new IllegalArgumentException("Check view crosses its stored identity or workspace");
        }
    }
}
