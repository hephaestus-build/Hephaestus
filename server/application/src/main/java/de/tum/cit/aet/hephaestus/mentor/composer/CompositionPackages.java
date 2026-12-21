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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Builds the checked package for a copy on the work. */
final class CompositionPackages {
    private CompositionPackages() {}

    static FeedbackPackage review(ReviewOnWork.ComposedReview review, @Nullable String publicationContext) {
        return review(review, publicationContext, List.of());
    }

    static FeedbackPackage review(
            ReviewOnWork.ComposedReview review, @Nullable String publicationContext, List<UUID> quietBasis) {
        var refs = new ArrayList<Evidence.Ref>();
        if (review.summary() != null) refs.addAll(review.summary().basedOn());
        review.inline().forEach(note -> refs.addAll(note.basedOn()));
        review.withheld().forEach(decision -> refs.addAll(decision.basedOn()));
        boolean quiet = review.summary() == null && review.inline().isEmpty();
        var composedIds = distinct(refs);
        var resultIds = quiet && !quietBasis.isEmpty() ? quietBasis : composedIds;
        var composition = new ArrayList<ComposedFeedback>();
        if (!resultIds.isEmpty()) {
            var copies = new ArrayList<CopySupport>();
            if (review.summary() != null)
                copies.add(new CopySupport(
                        FeedbackCopyKind.SUMMARY, 0, support(review.summary().basedOn())));
            for (int index = 0; index < review.inline().size(); index++)
                copies.add(new CopySupport(
                        FeedbackCopyKind.LINE_NOTE,
                        index + (review.summary() == null ? 0 : 1),
                        support(review.inline().get(index).basedOn())));
            var withheld = new ArrayList<QuietDecision>();
            review.withheld()
                    .forEach(decision -> withheld.add(
                            new QuietDecision(support(decision.basedOn()), decision.reason(), decision.witnessIds())));
            var notOffered = resultIds.stream()
                    .filter(id -> !composedIds.contains(id))
                    .map(id -> new Support(id, null))
                    .toList();
            if (!notOffered.isEmpty())
                withheld.add(new QuietDecision(notOffered, QuietDecision.NOT_COMPOSED, List.of()));
            composition.add(new ComposedFeedback(
                    FeedbackDestination.ON_WORK,
                    resultIds,
                    review.summary() == null ? null : review.summary().body(),
                    review.inline().stream()
                            .map(note -> new ComposedFeedback.Note(
                                    UUID.fromString(note.anchor().problemId()),
                                    note.anchor().citationIndex(),
                                    note.body()))
                            .toList(),
                    quiet ? FeedbackStopReason.COMPOSER_WITHHELD : null,
                    new FeedbackCompositionTrace(copies, withheld, null, null),
                    null));
        }
        return request(composition, true, publicationContext);
    }

    private static FeedbackPackage request(
            List<ComposedFeedback> composition, boolean publicComposition, @Nullable String publicationContext) {
        var basis = new LinkedHashSet<UUID>();
        composition.forEach(piece -> basis.addAll(piece.resultIds()));
        return new FeedbackPackage(
                List.copyOf(basis), composition, publicComposition, publicComposition ? publicationContext : null);
    }

    private static List<UUID> distinct(List<Evidence.Ref> refs) {
        var ids = new LinkedHashSet<UUID>();
        refs.forEach(ref -> ids.add(UUID.fromString(ref.resultId())));
        return List.copyOf(ids);
    }

    private static List<Support> support(List<Evidence.Ref> refs) {
        return refs.stream()
                .map(ref -> new Support(
                        UUID.fromString(ref.resultId()),
                        ref.problemId() == null ? null : UUID.fromString(ref.problemId())))
                .toList();
    }
}
