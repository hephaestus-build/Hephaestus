package de.tum.cit.aet.hephaestus.mentoring.conversations.review.board;

import de.tum.cit.aet.hephaestus.reviews.runs.spi.SealedReviewReads;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NullMarked;

/** A board seal read that the assessment boundary allows: the sealed rows of its own board review. */
@NullMarked
public record SealedRowsFixture(SealedReviewReads sealed) {
    public List<String> summaries(long workspace, long board, UUID review) {
        return sealed.forBoard(workspace, board, review).stream()
                .map(row -> row.check().candidate().summary())
                .toList();
    }
}
