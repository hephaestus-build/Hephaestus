package de.tum.cit.aet.hephaestus.mentoring;

import de.tum.cit.aet.hephaestus.reviews.runs.spi.SealedReviewReads;
import java.util.UUID;
import org.jspecify.annotations.NullMarked;

/** Mentor code outside the board seal that reads the sealed rows, which the assessment boundary rejects. */
@NullMarked
public record SealedRowsOutsideBoardFixture(SealedReviewReads sealed) {
    public int count(long workspace, long board, UUID review) {
        return sealed.forBoard(workspace, board, review).size();
    }
}
