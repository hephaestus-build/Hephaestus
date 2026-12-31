package de.tum.cit.aet.hephaestus.mentoring.together;

/** The address of a session. It never changes. */
public final class Sessions {
    private Sessions() {}

    /** A person has one Mentor in each workspace. */
    public static String mentor(long workspaceId, long person) {
        return "mentor:" + workspaceId + "/" + person;
    }

    /** The one session that writes on the item. */
    public static String work(long itemId) {
        return "work:" + itemId;
    }
}
