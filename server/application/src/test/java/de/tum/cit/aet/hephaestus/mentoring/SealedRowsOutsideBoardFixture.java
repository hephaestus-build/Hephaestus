package de.tum.cit.aet.hephaestus.mentoring;

import de.tum.cit.aet.hephaestus.reviews.checks.contract.BoardFindings;
import java.util.UUID;
import org.jspecify.annotations.NullMarked;

/** Mentor code outside the board seal that reads the Findings of a board, which the assessment boundary rejects. */
@NullMarked
public record SealedRowsOutsideBoardFixture(BoardFindings findings) {
    public int count(long workspace, long board, UUID review) {
        return findings.ofReview(workspace, board, review).size();
    }
}
