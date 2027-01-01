package de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.git;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class CommitMessages {
    private CommitMessages() {}

    /**
     * What names people, such as {@code Co-authored-by: Name <address>}, with the lines that continue it: Git reads an
     * indented line as a part of the trailer before it. A squashed commit has such lines in the middle of its message too.
     */
    private static final Pattern TRAILER =
            Pattern.compile("(?im)^(?<key>[ \\t]*(?:[a-z0-9-]+-by|cc)[ \\t]*:)(?<people>.*(?:\\R[ \\t]+\\S.*)*+)");

    /**
     * A word that is an address: its domain ends in letters. A package with its version, a handle and a link are none.
     */
    private static final String ADDRESS_WORD = "(?<![^\\s<>,;()\\[\\]\"])(?![^\\s<>,;()\\[\\]\"]*://)"
            + "[^\\s<>@,;()\\[\\]\"]++@[^\\s<>@,;:()\\[\\]\"/]++"
            + "(?<=\\.(?:\\p{L}{2,63}|xn--[a-zA-Z0-9-]{1,59})\\.?)(?![@:/]\\S)";

    private static final Pattern ADDRESS =
            Pattern.compile(" ?+(?:<(?![^<>]*://)(?=[^<>\\r\\n]*+>)[^<>\\r\\n]*[^<>\\s]@[^<>\\r\\n]*+>|\\("
                    + ADDRESS_WORD + "\\)|" + ADDRESS_WORD + ")");

    public static String withoutTrailerAddresses(String message) {
        return TRAILER.matcher(message)
                .replaceAll(trailer -> Matcher.quoteReplacement(trailer.group("key")
                        + ADDRESS.matcher(trailer.group("people")).replaceAll("")));
    }
}
