package de.tum.cit.aet.hephaestus.reviews.result;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/** Links between problems and the results that reported them in a workspace. */
public interface ProblemLinks {
    /** Maps each problem found in the workspace to its result. */
    Map<UUID, UUID> parents(long workspaceId, Collection<UUID> problemIds);
}
