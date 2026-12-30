package de.tum.cit.aet.hephaestus.mentor.feedback;

import java.util.Collection;
import java.util.Map;

/**
 * How far each person lets the points about them go. The sessions agree in normal language what to say. Java only
 * keeps a point that a person holds private off the work.
 */
public interface ContributionPreferences {

    /**
     * Joins the caller's transaction and locks the answers until it ends. The answer has an entry for every source.
     * Only {@link Allowed#YES} lets a copy with that source go out. A Critical or Major problem is always
     * {@link Allowed#YES}.
     */
    Map<WorkContributions.Source, Allowed> hold(
            long workspaceId, long itemId, Collection<WorkContributions.Source> sources);

    enum Allowed {
        YES,
        /** Never for a Critical or Major problem: others on the work rely on it. */
        NO,
        UNKNOWN
    }
}
