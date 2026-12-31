package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/**
 * What the Mentor reads before it carries out a stored request to resolve a thread on the work: the results that a note
 * rests on, and where each problem stands after the later results. It decides neither the audience nor the use of their
 * sources.
 */
@NamedInterface(name = "result", propagate = false)
public interface ThreadEvidence {
    /** The facts of the results that a feedback rests on, in no order. */
    List<ResultFacts> basis(long workspaceId, UUID feedbackId);

    /** The facts of the workspace's results among {@code resultIds}, which decide a standing, in no order. */
    List<ResultFacts> deciding(long workspaceId, Collection<UUID> resultIds);

    /** Where each of {@code problemIds} stands now. A problem without a sighting that counts has no row. */
    List<Standing> standing(long workspaceId, Collection<UUID> problemIds);
}
