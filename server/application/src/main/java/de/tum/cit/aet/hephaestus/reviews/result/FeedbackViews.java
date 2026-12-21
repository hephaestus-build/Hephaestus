package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.profile.ProfileEvidence;
import de.tum.cit.aet.hephaestus.reviews.result.trend.WorkResolution;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewBoundResultDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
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

    /**
     * How the work after each requested feedback resolves it, keyed by feedback id in the order of {@code requests}.
     * Each request reads the opportunities among {@code allowed} of its own practice and developer. The caller has
     * already checked {@code allowed}, current sources included, so the resolution reads no freshness of its own.
     */
    Map<UUID, WorkResolution> opportunities(
            long workspaceId, Collection<ResultFacts> allowed, List<OpportunityRequest> requests);

    /**
     * What the profile names of each of {@code facts}, in their order: its work and its practice. The read checks no
     * sources, because the profile asks none of them whether they are current.
     */
    List<ProfileEvidence> profile(long workspaceId, Collection<ResultFacts> facts);

    /** A feedback that the work after its preparation can resolve: its practice, its developer and when it was made. */
    @NamedInterface(name = "result", propagate = false)
    record OpportunityRequest(UUID feedbackId, long practiceId, long developerId, Instant preparedAt) {}
}
