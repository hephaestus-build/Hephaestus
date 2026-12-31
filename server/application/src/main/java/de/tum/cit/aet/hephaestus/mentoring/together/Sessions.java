package de.tum.cit.aet.hephaestus.mentoring.together;

import org.jspecify.annotations.Nullable;

/** The address of a session. It never changes. */
public final class Sessions {
    private static final String MENTOR = "mentor:";
    private static final String WORK = "work:";
    /** The sender of a removal that the author of the work asked for. It is no session, and it names no person. */
    static final String AUTHOR = "author";

    private Sessions() {}

    /** A person has one Mentor in each workspace. */
    public static String mentor(long workspaceId, long person) {
        return MENTOR + workspaceId + "/" + person;
    }

    /** The one session that writes on the item. */
    public static String work(long itemId) {
        return WORK + itemId;
    }

    /** The item of a work session's address. Null for another kind of session. */
    static @Nullable Long itemOf(String session) {
        return session.startsWith(WORK) ? Long.valueOf(session.substring(WORK.length())) : null;
    }

    /** The person of a Mentor's address in this workspace. Null for another kind of session or another workspace. */
    public static @Nullable Long personOf(long workspaceId, String session) {
        String prefix = MENTOR + workspaceId + "/";
        return session.startsWith(prefix) ? Long.valueOf(session.substring(prefix.length())) : null;
    }
}
