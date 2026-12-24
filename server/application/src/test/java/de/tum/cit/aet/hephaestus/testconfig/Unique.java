package de.tum.cit.aet.hephaestus.testconfig;

import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/**
 * Names and ids that no other test has, nor an earlier run on the same database. The database keeps the rows of every
 * test, so a fixed login, slug or provider id belongs to whichever test wrote it first.
 */
public final class Unique {

    // Below 2^53, so that a JSON reader keeps every digit.
    private static final AtomicLong IDS = new AtomicLong(System.currentTimeMillis() * 1_000);

    private Unique() {}

    /** An id as a provider gives it. */
    public static long id() {
        return IDS.incrementAndGet();
    }

    /** As {@link #id}, for an answer of GitHub's GraphQL API, which gives a {@code databaseId} as a 32-bit integer. */
    public static long gitHubId() {
        return 1 + id() % Integer.MAX_VALUE;
    }

    /** The prefix with a suffix that makes it a valid login, slug or repository name of its own. */
    public static String name(String prefix) {
        return prefix + "-" + Long.toString(id(), Character.MAX_RADIX);
    }

    /** As {@link #name}, for the slug of a workspace, which has at most 51 characters. */
    public static String slug(String prefix) {
        return name(prefix.substring(0, Math.min(prefix.length(), 40)));
    }

    /** A slug that only a personal space can have: 16 characters of lowercase base32, here one letter per hex digit. */
    public static String personalSlug() {
        return "me--"
                + HexFormat.of()
                        .toHexDigits(id())
                        .chars()
                        .mapToObj(digit -> String.valueOf((char) ('a' + Character.digit(digit, 16))))
                        .collect(Collectors.joining());
    }
}
