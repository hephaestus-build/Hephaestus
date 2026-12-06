package de.tum.cit.aet.hephaestus.agent.composer;

import de.tum.cit.aet.hephaestus.agent.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackStopReason;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

/** Builds packages by the same calls the composer and closing use. */
public final class FeedbackPackageFixtures {
    private FeedbackPackageFixtures() {}

    public static FeedbackPackage nothingNew(FeedbackDestination destination, UUID result) {
        return CompositionPackages.withheld(destination, FeedbackStopReason.NOTHING_NEW, List.of(result));
    }

    public static FeedbackPackage mixedPrivateBatch(
            FeedbackDestination destination, UUID result, UUID sibling, boolean answered) {
        var authored = quiet(destination, sibling);
        if (answered) {
            var state = mixedPrivate(result, "answered", sibling, UUID.randomUUID());
            return CompositionPackages.withPrivateWithholdings(
                    authored, destination, state.nothingNew().getOrDefault(destination, List.of()));
        }
        return new FeedbackPackage(
                List.of(sibling, result),
                List.of(
                        authored.composition().getFirst(),
                        quiet(destination, result).composition().getFirst()),
                false,
                null);
    }

    static Admission mixedPrivate(UUID result, String slug, UUID sibling, UUID problem) {
        var response = new JsonMapper().readTree("""
            {
              "admitted": [
                {"resultId":"%1$s","practiceSlug":"%2$s","outcome":"NOT_MET","problems":[{"id":"%4$s"}]},
                {"resultId":"%3$s","practiceSlug":"offered","outcome":"NOT_MET","problems":[{"id":"%5$s"}]}
              ],
              "practicePageSupport": {"state":"COMPLETE","readAt":"2026-10-14T00:00:00Z","practices":[
                {"practiceSlug":"%2$s","decision":"RECENTLY_SURFACED","occurrences":[]},
                {"practiceSlug":"offered","decision":"ADMIT","occurrences":[]}
              ]},
              "conversationEligibility": {"state":"COMPLETE","readAt":"2026-10-14T00:00:00Z","results":[
                {"resultId":"%1$s","decision":"GATE_REFUSED","stopReason":"NOTHING_NEW"},
                {"resultId":"%3$s","decision":"ADMIT"}
              ]}
            }
            """.formatted(result, slug, sibling, problem, UUID.randomUUID()));
        return Admission.of(response, Map.of())
                .forComposition(
                        Set.of(problem),
                        Map.of(
                                FeedbackDestination.PRACTICE_PAGE, List.of(result),
                                FeedbackDestination.CONVERSATION, List.of(result)));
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
