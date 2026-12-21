package de.tum.cit.aet.hephaestus.mentor.composer;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.ComposedFeedback;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace.CopySupport;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace.QuietDecision;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace.Support;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Packages for stored feedback and its receipts, including earlier private cards. */
public final class FeedbackPackageFixtures {
    private FeedbackPackageFixtures() {}

    public static FeedbackPackage nothingNew(FeedbackDestination destination, UUID result) {
        return withheld(destination, result, FeedbackStopReason.NOTHING_NEW, QuietDecision.NOT_COMPOSED);
    }

    public static FeedbackPackage quietBatch(FeedbackDestination destination, List<UUID> results) {
        return new FeedbackPackage(
                results,
                results.stream()
                        .map(result -> quiet(destination, result).composition().getFirst())
                        .toList(),
                false,
                null);
    }

    public static FeedbackPackage withPending(FeedbackDestination destination, UUID authored, List<UUID> pending) {
        var pieces = new ArrayList<>(quiet(destination, authored).composition());
        var ids = new ArrayList<>(List.of(authored));
        for (var id : pending) {
            ids.add(id);
            pieces.add(nothingNew(destination, id).composition().getFirst());
        }
        return new FeedbackPackage(ids, pieces, false, null);
    }

    public static FeedbackPackage pageCard(UUID result) {
        var trace = new FeedbackCompositionTrace(
                List.of(new CopySupport(FeedbackCopyKind.SUMMARY, 0, List.of(new Support(result, null)))),
                List.of(),
                null,
                result);
        var page = new ComposedFeedback.Page(
                "Check error paths", "Keep the cause when an operation fails.", "Add a focused regression test.");
        var card = new ComposedFeedback(
                FeedbackDestination.PRACTICE_PAGE, List.of(result), null, List.of(), null, trace, page);
        return new FeedbackPackage(List.of(result), List.of(card), false, null);
    }

    public static FeedbackPackage mixedPrivateBatch(
            FeedbackDestination destination, UUID result, UUID sibling, boolean answered) {
        var authored = quiet(destination, sibling);
        if (answered) {
            return withPending(destination, sibling, List.of(result));
        }
        return new FeedbackPackage(
                List.of(sibling, result),
                List.of(
                        authored.composition().getFirst(),
                        quiet(destination, result).composition().getFirst()),
                false,
                null);
    }

    private static FeedbackPackage withheld(
            FeedbackDestination destination, UUID result, FeedbackStopReason reason, String decision) {
        var ids = List.of(result);
        var trace = new FeedbackCompositionTrace(
                List.of(),
                List.of(new QuietDecision(List.of(new Support(result, null)), decision, List.of())),
                null,
                destination == FeedbackDestination.ON_WORK ? null : result);
        var piece = new ComposedFeedback(destination, ids, null, List.of(), reason, trace, null);
        return new FeedbackPackage(ids, List.of(piece), destination == FeedbackDestination.ON_WORK, null);
    }

    public static FeedbackPackage quiet(FeedbackDestination destination, UUID result) {
        var support = List.of(new Evidence.Ref(result.toString(), null));
        if (destination == FeedbackDestination.ON_WORK)
            return CompositionPackages.review(
                    new ReviewOnWork.ComposedReview(
                            null, List.of(), List.of(new ReviewOnWork.Withheld(support, "BELOW_BAR", List.of()))),
                    null);
        return withheld(destination, result, FeedbackStopReason.COMPOSER_WITHHELD, "BELOW_BAR");
    }

    public static FeedbackPackage raised(UUID result) {
        var support = List.of(new Evidence.Ref(result.toString(), null));
        return CompositionPackages.review(
                new ReviewOnWork.ComposedReview(
                        new ReviewOnWork.Summary("Add a focused regression test.", support), List.of(), List.of()),
                null);
    }
}
