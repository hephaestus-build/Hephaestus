package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/** The result of each problem that a team message rests on. */
public interface ProblemResults {
    /** The result ids of the named problems in this workspace. The caller checks whether the reader may use each result. */
    Map<UUID, UUID> resultsOf(long workspaceId, Collection<UUID> problemIds);
}
