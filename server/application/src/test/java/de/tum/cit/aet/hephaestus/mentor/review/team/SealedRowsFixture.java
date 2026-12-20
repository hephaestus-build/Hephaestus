package de.tum.cit.aet.hephaestus.mentor.review.team;

import de.tum.cit.aet.hephaestus.reviews.practices.spi.SealedReviewReads;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NullMarked;

/** A team seal read that the assessment boundary allows: the sealed rows of its own team review. */
@NullMarked
public record SealedRowsFixture(SealedReviewReads sealed) {
    public List<String> summaries(long workspace, UUID team, UUID review) {
        return sealed.forTeam(workspace, team, review).stream()
                .map(row -> row.result().candidate().summary())
                .toList();
    }
}
