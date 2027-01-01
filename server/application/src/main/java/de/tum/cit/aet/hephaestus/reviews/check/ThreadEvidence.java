package de.tum.cit.aet.hephaestus.reviews.check;

import de.tum.cit.aet.hephaestus.reviews.model.CheckFacts;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/**
 * What the Mentor reads before it carries out a stored request to resolve a thread on the work: the checks that a note
 * rests on, and where each problem stands after the later checks. It decides neither the audience nor the use of their
 * sources.
 */
@NamedInterface(name = "check", propagate = false)
public interface ThreadEvidence {
    /** The facts of the checks that a feedback rests on, in no order. */
    List<CheckFacts> basis(long workspaceId, UUID feedbackId);

    /** The facts of the workspace's checks among {@code checkIds}, which decide a standing, in no order. */
    List<CheckFacts> deciding(long workspaceId, Collection<UUID> checkIds);

    /** Where each of {@code problemIds} stands now. A problem without a finding that counts has no row. */
    List<Standing> standing(long workspaceId, Collection<UUID> problemIds);
}
