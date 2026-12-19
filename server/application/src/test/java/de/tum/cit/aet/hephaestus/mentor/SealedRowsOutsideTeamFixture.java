package de.tum.cit.aet.hephaestus.mentor;

import de.tum.cit.aet.hephaestus.reviews.practices.spi.SealedReviewReads;
import java.util.UUID;
import org.jspecify.annotations.NullMarked;

/** Mentor code outside the team seal that reads the sealed rows, which the assessment boundary rejects. */
@NullMarked
public record SealedRowsOutsideTeamFixture(SealedReviewReads sealed) {
    public int count(long workspace, UUID team, UUID review) {
        return sealed.forTeam(workspace, team, review).size();
    }
}
