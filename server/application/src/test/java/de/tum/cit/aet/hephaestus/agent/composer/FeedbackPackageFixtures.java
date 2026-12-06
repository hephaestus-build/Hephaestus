package de.tum.cit.aet.hephaestus.agent.composer;

import de.tum.cit.aet.hephaestus.agent.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackStopReason;
import java.util.List;
import java.util.UUID;

/** Builds packages by the same calls the composer and closing use. */
public final class FeedbackPackageFixtures {
    private FeedbackPackageFixtures() {}

    public static FeedbackPackage nothingNew(FeedbackDestination destination, UUID result) {
        return CompositionPackages.withheld(destination, FeedbackStopReason.NOTHING_NEW, List.of(result));
    }

    public static FeedbackPackage quiet(FeedbackDestination destination, UUID result) {
        var support = List.of(new Evidence.Ref(result.toString(), null));
        if (destination == FeedbackDestination.ON_WORK)
            return CompositionPackages.review(
                    new ReviewOnWork.ComposedReview(
                            null, List.of(), List.of(new ReviewOnWork.Withheld(support, "BELOW_BAR", List.of()))),
                    null);
        var piece = new PrivateFeedback.Piece(
                destination.name(),
                "focused-tests",
                "WITHHOLD",
                support,
                null,
                "BELOW_BAR",
                List.of(),
                null,
                null,
                null,
                null);
        return CompositionPackages.piece(piece, List.of(), result.toString());
    }

    public static FeedbackPackage raised(UUID result) {
        var support = List.of(new Evidence.Ref(result.toString(), null));
        return CompositionPackages.review(
                new ReviewOnWork.ComposedReview(
                        new ReviewOnWork.Summary("Add a focused regression test.", support), List.of(), List.of()),
                null);
    }
}
