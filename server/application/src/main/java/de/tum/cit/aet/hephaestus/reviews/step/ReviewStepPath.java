package de.tum.cit.aet.hephaestus.reviews.step;

import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * The place of a step in its program, as the client of the runner builds it ({@code review-steps.ts}). A segment is a
 * fixed word of the package, then the first 32 characters of the digest of the loop key, then the number of the vote:
 * {@code check-files/read[…]/judge~2}. The path stays longer than the contents, so it never holds the loop key itself.
 *
 * @param names the fixed word of each segment
 */
record ReviewStepPath(
        String value,
        @Nullable String parent,
        List<String> names,
        @Nullable String keyDigest) {
    private static final int KEY_DIGEST = 32;
    private static final Pattern SEGMENT =
            Pattern.compile("([a-z0-9]++(?:-[a-z0-9]++)*+)(?:\\[([0-9a-f]{32})])?(?:~[1-9][0-9]{0,5})?");

    static Optional<ReviewStepPath> parse(String value) {
        if (value.length() > ReviewStepLimits.PATH) return Optional.empty();
        var names = new ArrayList<String>();
        String keyDigest = null;
        for (String segment : value.split("/", -1)) {
            var matcher = SEGMENT.matcher(segment);
            if (!matcher.matches()) return Optional.empty();
            names.add(matcher.group(1));
            keyDigest = matcher.group(2);
            if (matcher.group(1).length() > ReviewStepLimits.NAME) return Optional.empty();
        }
        int last = value.lastIndexOf('/');
        return Optional.of(
                new ReviewStepPath(value, last < 0 ? null : value.substring(0, last), List.copyOf(names), keyDigest));
    }

    /** The place of the outermost step of a run: one segment, with the key of the package and the identity of the run. */
    static String root(String packageKey, String identity) {
        return packageKey + "[" + digestOf(identity) + "]";
    }

    /** The first segment. */
    String root() {
        int first = value.indexOf('/');
        return first < 0 ? value : value.substring(0, first);
    }

    /** The last fixed word. Public, because the insert of a step calls it in an expression, which finds no other method. */
    public String name() {
        return names.getLast();
    }

    /** Whether the path holds the digest of exactly this loop key. */
    boolean isRoundOf(@Nullable String loopKey) {
        if (loopKey == null || keyDigest == null) return loopKey == null && keyDigest == null;
        return keyDigest.equals(digestOf(loopKey));
    }

    private static String digestOf(String loopKey) {
        return CanonicalDigest.sha256Hex(loopKey).substring(0, KEY_DIGEST);
    }
}
