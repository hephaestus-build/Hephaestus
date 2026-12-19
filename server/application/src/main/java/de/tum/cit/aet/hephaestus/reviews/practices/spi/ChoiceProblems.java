package de.tum.cit.aet.hephaestus.reviews.practices.spi;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * The evidence behind a team message's problems and choices. A problem goes with its result, and a result keeps
 * its practice.
 */
public interface ChoiceProblems {
    /**
     * The result and practice ids of the requested problems in this workspace. The caller checks whether the
     * reader may use each result.
     */
    Map<UUID, Evidence> findIn(long workspaceId, Collection<UUID> problemIds);

    record Evidence(UUID resultId, long practiceId) {}
}
