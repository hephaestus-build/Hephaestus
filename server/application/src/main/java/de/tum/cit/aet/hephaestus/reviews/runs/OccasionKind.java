package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import java.util.List;
import java.util.Set;

/**
 * How an occasion reaches its readiness edge, the moment the server derives which practices run (ADR 0069). Practice
 * authors only choose which events a practice reviews on.
 */
public enum OccasionKind {
    /** The first or a renewed moment for feedback: it joins the quiet window and measures every practice it selects. */
    MILESTONE,
    /** It joins the quiet window and measures only the practices it selects that have no current result. */
    CONTINUING,
    /** It never joins a window. It is a readiness edge at once and measures as a continuing occasion does. */
    IMMEDIATE;

    private static final Set<EventType> MILESTONES =
            Set.of(EventType.OPENED, EventType.READY_FOR_REVIEW, EventType.PUBLISHED);

    private static final Set<EventType> CONTINUES = Set.of(
            EventType.EDITED,
            EventType.NEW_VERSION,
            EventType.CI_COMPLETED,
            EventType.SETTLED,
            EventType.UNKNOWN_CHANGE,
            EventType.CARRIED,
            EventType.CLOSED_ISSUE_EDITED);

    /** The names of the events after which an item is finished. An earlier occasion starts no review then. */
    static final List<String> ENDS =
            List.of(EventType.CLOSED.wire(), EventType.MERGED.wire(), EventType.ARCHIVED.wire());

    public static OccasionKind of(EventType event) {
        if (MILESTONES.contains(event)) return MILESTONE;
        return CONTINUES.contains(event) ? CONTINUING : IMMEDIATE;
    }

    public static boolean ends(EventType event) {
        return ENDS.contains(event.wire());
    }

    public boolean joinsWindow() {
        return this != IMMEDIATE;
    }
}
