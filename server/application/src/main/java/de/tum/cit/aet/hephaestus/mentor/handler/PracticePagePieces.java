package de.tum.cit.aet.hephaestus.mentor.handler;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.ComposedFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace.CopySupport;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace.QuietDecision;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace.Support;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** The pieces of feedback that the decisions about the practice page become. */
final class PracticePagePieces {
    /** The sentence before the result's own words in a note. Hephaestus reads the note and answers in its own words. */
    static final String NOTE = "A practice review of the developer's own work recorded one observation to talk about.";

    private PracticePagePieces() {}

    /** The server's own note about one result, for the person's next conversation. */
    static ComposedFeedback note(AdmittedResultSnapshot row) {
        var basis = new Support(row.id(), null);
        return new ComposedFeedback(
                FeedbackDestination.CONVERSATION,
                List.of(row.id()),
                NOTE + "\n\n" + row.candidate().summary(),
                List.of(),
                null,
                new FeedbackCompositionTrace(
                        List.of(new CopySupport(FeedbackCopyKind.CHAT_TURN, 0, List.of(basis))),
                        List.of(),
                        null,
                        row.id()),
                null);
    }

    /** A card that the mentor wrote. */
    static ComposedFeedback card(Set<Support> basis, UUID primary, ComposedFeedback.Page page) {
        return new ComposedFeedback(
                FeedbackDestination.PRACTICE_PAGE,
                resultIds(basis),
                null,
                List.of(),
                null,
                new FeedbackCompositionTrace(
                        List.of(new CopySupport(FeedbackCopyKind.SUMMARY, 0, List.copyOf(basis))),
                        List.of(),
                        null,
                        primary),
                page);
    }

    /** No card, as the mentor decided. */
    static ComposedFeedback withheld(Set<Support> basis, UUID primary) {
        return new ComposedFeedback(
                FeedbackDestination.PRACTICE_PAGE,
                resultIds(basis),
                null,
                List.of(),
                FeedbackStopReason.COMPOSER_WITHHELD,
                new FeedbackCompositionTrace(
                        List.of(),
                        List.of(new QuietDecision(List.copyOf(basis), "BELOW_BAR", List.of())),
                        null,
                        primary),
                null);
    }

    /** The page has nothing new to say about the practice of these results, as the support read decided. */
    static ComposedFeedback closed(List<UUID> resultIds) {
        return new ComposedFeedback(
                FeedbackDestination.PRACTICE_PAGE,
                resultIds,
                null,
                List.of(),
                FeedbackStopReason.NOTHING_NEW,
                new FeedbackCompositionTrace(
                        List.of(),
                        List.of(new QuietDecision(
                                resultIds.stream()
                                        .map(id -> new Support(id, null))
                                        .toList(),
                                QuietDecision.NOT_COMPOSED,
                                List.of())),
                        null,
                        resultIds.getFirst()),
                null);
    }

    private static List<UUID> resultIds(Set<Support> basis) {
        var ids = new LinkedHashSet<UUID>();
        basis.forEach(support -> ids.add(support.resultId()));
        return List.copyOf(ids);
    }
}
