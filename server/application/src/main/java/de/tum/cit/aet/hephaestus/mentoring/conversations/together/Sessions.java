package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import org.jspecify.annotations.Nullable;

/** The address of a session. It never changes. */
public final class Sessions {
    private static final String PERSONAL = "personal:";
    private static final String SHARED = "shared:";
    /** The sender of a removal that the author of the work asked for. It is no session, and it names no person. */
    static final String AUTHOR = "author";
    /** The sender of a removal that the erasure of a person needs. It is no session, and it names no person. */
    static final String ERASURE = "erasure";

    private Sessions() {}

    /** A person has one personal session in each workspace. */
    public static String personal(long workspaceId, long person) {
        return PERSONAL + workspaceId + "/" + person;
    }

    /** The one session that writes on the item. */
    public static String shared(long itemId) {
        return SHARED + itemId;
    }

    /** The session that talks with the people of one place, as {@code ObservedItems.place} names it. */
    public static String place(String name) {
        return SHARED + name;
    }

    /** The item of a shared session's address. Null for another kind of session. */
    static @Nullable Long itemOf(String session) {
        return session.startsWith(SHARED) ? Long.valueOf(session.substring(SHARED.length())) : null;
    }

    /** The person of a personal session's address in this workspace. Null for another kind of session or another workspace. */
    public static @Nullable Long personOf(long workspaceId, String session) {
        String prefix = PERSONAL + workspaceId + "/";
        return session.startsWith(prefix) ? Long.valueOf(session.substring(prefix.length())) : null;
    }
}
