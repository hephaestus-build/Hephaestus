package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewBoundResultDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/** The results that a piece of feedback rests on, as a staff read of the feedback shows them. */
@NamedInterface(name = "result", propagate = false)
public interface FeedbackViews {
    /**
     * One bound result for each id of {@code orderedIds}, in that order: a repeated id gives the same result again.
     * Each id must be among {@code facts}. Only a {@code permitted} id shows its summary.
     */
    List<ReviewBoundResultDTO> bound(
            long workspaceId, Collection<ResultFacts> facts, Set<UUID> permitted, List<UUID> orderedIds);

    /** The currentness of each of {@code facts}, in their order. The read checks the sources of all of them at once. */
    List<Currentness> currentness(long workspaceId, Collection<ResultFacts> facts);
}
