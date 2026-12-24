package de.tum.cit.aet.hephaestus.workspaces.spi;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The feedback mode in force for each practice now, resolved practice, group, workspace, then instance, and where its
 * feedback may appear.
 */
public interface FeedbackModeQuery {
    /**
     * Each practice's mode and where its feedback may appear, for the delivery gate, the contact policy and the
     * composer. A stopped practice keeps its mode and has no place. A practice outside the workspace has no entry;
     * callers treat it as {@link FeedbackMode#OFF}.
     */
    Map<Long, FeedbackPlaces> effectivePlaces(long workspaceId, Collection<Long> practiceIds);

    default Map<Long, FeedbackMode> effectiveModes(long workspaceId, Collection<Long> practiceIds) {
        Map<Long, FeedbackMode> modes = new LinkedHashMap<>();
        effectivePlaces(workspaceId, practiceIds).forEach((practiceId, places) -> modes.put(practiceId, places.mode()));
        return modes;
    }
}
