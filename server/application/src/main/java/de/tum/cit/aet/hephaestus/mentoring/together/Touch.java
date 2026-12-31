package de.tum.cit.aet.hephaestus.mentoring.together;

import java.util.UUID;

/** What a piece of news touches, and what the text of a send depends on. */
public final class Touch {
    public static final String REVISION = "revision";

    /** A briefing for every session on the item. The text of each send depends on it. */
    public static final String BRIEFING = "briefing";

    public static final String THREAD = "thread:";

    private Touch() {}

    public static String result(UUID problem) {
        return "result:" + problem;
    }

    public static String thread(String id) {
        return THREAD + id;
    }

    public static String briefing(String person) {
        return "briefing:" + person;
    }

    public static String advice(String person) {
        return "advice:" + person;
    }

    public static String entry(EntryKey key) {
        return "entry:" + key.text();
    }
}
