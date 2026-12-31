package de.tum.cit.aet.hephaestus.mentoring.review.board;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPlaces;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.PreviousBoardReview;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.SealedBoardResult;
import de.tum.cit.aet.hephaestus.reviews.spi.StoppedPractices;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** Reads what the feedback of a board review may rest on now. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class BoardFeedbackRead {
    private final SealedReviewReads reads;
    private final FeedbackModeQuery modes;
    private final StoppedPractices stopped;
    private final ObjectMapper json;

    public sealed interface Read {}

    public record Found(long board, BoardFeedbackPacket packet) implements Read {}

    public record Silent(BoardSilence reason) implements Read {}

    /**
     * Everybody who opens the board reads the feedback, so it rests only on practices whose feedback Hephaestus shows on
     * the work unasked. A practice that an admin stopped after the review was asked for stays out, also when it was
     * resumed.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Read read(long workspace, long board, UUID review) {
        var current = reads.forBoard(workspace, board, review);
        if (current.isEmpty()) return new Silent(BoardSilence.NOTHING_TO_SAY);
        var previous = reads.previousForBoard(workspace, board, review);
        var places = modes.effectivePlaces(
                workspace,
                Stream.concat(current.stream(), previous.stream().flatMap(earlier -> earlier.results().stream()))
                        .map(row -> row.result().candidate().practiceId())
                        .distinct()
                        .toList());
        var ended = stopped.ofReview(workspace, review);
        Predicate<SealedBoardResult> shown = row -> {
            long practice = row.result().candidate().practiceId();
            return !ended.contains(practice)
                    && places.getOrDefault(practice, FeedbackPlaces.of(FeedbackMode.OFF))
                            .allowsUnasked(FeedbackDestination.ON_WORK);
        };
        var rows = current.stream().filter(shown).toList();
        if (rows.isEmpty()) return new Silent(BoardSilence.NOT_ENABLED);
        return BoardFeedbackPacket.of(json, review, rows, earlier(previous, shown))
                .<Read>map(packet -> new Found(board, packet))
                .orElseGet(() -> new Silent(BoardSilence.TOO_LARGE));
    }

    private static @Nullable PreviousBoardReview earlier(
            Optional<PreviousBoardReview> previous, Predicate<SealedBoardResult> shown) {
        if (previous.isEmpty()) return null;
        List<SealedBoardResult> rows =
                previous.get().results().stream().filter(shown).toList();
        return new PreviousBoardReview(previous.get().reviewId(), rows);
    }
}
