package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import org.jspecify.annotations.Nullable;

/**
 * Whom a problem is told to: a person, or somebody who cannot sign in, such as the holder of a tool account that no
 * person has claimed. Both are named by their account.
 * Only a person has a personal session, so only a person has a private entry.
 */
public final class People {
    private static final String TOOL = "tool:";

    private People() {}

    public static String person(long accountId) {
        return Long.toString(accountId);
    }

    public static String toolAccount(long toolAccountId) {
        return TOOL + toolAccountId;
    }

    /** The account of a person. Null for a tool account without a person. */
    public static @Nullable Long account(String person) {
        return person.startsWith(TOOL) ? null : Long.valueOf(person);
    }

    /** The account behind the name, also of somebody who cannot sign in. */
    public static long anyAccount(String subject) {
        return Long.parseLong(subject.startsWith(TOOL) ? subject.substring(TOOL.length()) : subject);
    }

    /** The address of the person's personal session in the workspace. Null for a tool account without a person. */
    public static @Nullable String personal(long workspaceId, String person) {
        Long account = account(person);
        return account == null ? null : Sessions.personal(workspaceId, account);
    }
}
