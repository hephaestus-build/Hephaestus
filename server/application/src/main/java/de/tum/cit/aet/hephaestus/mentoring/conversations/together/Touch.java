package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import java.util.UUID;

/** What a piece of news touches, and what the text of a send depends on. */
public final class Touch {
    public static final String REVISION = "revision";

    public static final String THREAD = "thread:";

    private Touch() {}

    public static String problem(UUID problem) {
        return "problem:" + problem;
    }

    public static String thread(String id) {
        return THREAD + id;
    }

    public static String quiet(String person) {
        return "quiet:" + person;
    }

    /** Who wrote to Hephaestus. */
    public static String person(long account) {
        return "person:" + People.person(account);
    }

    public static String entry(EntryKey key) {
        return "entry:" + key.text();
    }

    /** Whether it names what is told in private. */
    static boolean isPrivate(String touch) {
        return touch.startsWith("entry:") && touch.endsWith("|private");
    }
}
