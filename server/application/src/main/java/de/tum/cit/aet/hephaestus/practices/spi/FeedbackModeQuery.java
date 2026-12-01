package de.tum.cit.aet.hephaestus.practices.spi;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

/** The feedback mode in force for each practice now, resolved practice, group, workspace, then instance. */
public interface FeedbackModeQuery {
    /** A practice outside the workspace has no entry; callers treat it as {@link FeedbackMode#OFF}. */
    Map<Long, FeedbackMode> effectiveModes(long workspaceId, Collection<Long> practiceIds);

    /** Each practice's mode and where its feedback may appear, for the contact policy and the composer. */
    default Map<Long, FeedbackPlaces> effectivePlaces(long workspaceId, Collection<Long> practiceIds) {
        Map<Long, FeedbackPlaces> places = new LinkedHashMap<>();
        effectiveModes(workspaceId, practiceIds)
                .forEach((practiceId, mode) -> places.put(practiceId, FeedbackPlaces.of(mode)));
        return places;
    }
}
