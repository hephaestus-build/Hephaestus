package de.tum.cit.aet.hephaestus.mentoring.conversations.review.board;

import de.tum.cit.aet.hephaestus.reviews.checks.contract.BoardFindings;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NullMarked;

/** A board seal read that the assessment boundary allows: the Findings of its own board review. */
@NullMarked
public record SealedRowsFixture(BoardFindings findings) {
    public List<String> statements(long workspace, long board, UUID review) {
        return findings.ofReview(workspace, board, review).stream()
                .map(BoardFindings.Found::statement)
                .toList();
    }
}
