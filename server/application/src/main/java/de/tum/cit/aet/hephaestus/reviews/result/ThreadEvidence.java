package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * What the Mentor reads to decide whether a thread on the work resolves or reopens: the result that occasioned the
 * decision, the results that a note rests on, and the problem lineage that later results recorded. It decides neither
 * the audience nor the use of their sources.
 */
@NamedInterface(name = "result", propagate = false)
public interface ThreadEvidence {
    /** The developer and item of a result, or empty for a missing result or a result of another workspace. */
    Optional<Owner> owner(long workspaceId, UUID resultId);

    /** The facts of the results that a feedback rests on, in no order. */
    List<ResultFacts> basis(long workspaceId, UUID feedbackId);

    /** The facts of the workspace's results among {@code resultIds}, which decide a standing, in no order. */
    List<ResultFacts> deciding(long workspaceId, Collection<UUID> resultIds);

    /**
     * Whether {@code resultId} proved one of {@code problemIds} No longer present, as
     * {@link ProblemLineageRepository#namesAny} reads it.
     */
    boolean namesAny(long workspaceId, UUID resultId, Collection<UUID> problemIds);

    /** Where each of {@code problemIds} stands now. A problem without standing has no row. */
    List<Standing> standing(long workspaceId, Collection<UUID> problemIds);

    /** Whose work a result judged: its developer, or null for a result without one, and its item. */
    @NamedInterface(name = "result", propagate = false)
    record Owner(@Nullable Long developerId, long itemId) {}
}
