package de.tum.cit.aet.hephaestus.reviews.workflows;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** The files of a Workflow version. */
final class WorkflowFiles {
    static final String ENTRY = "workflow.ts";
    /** What a Workflow reads and asks. Its method is then the one that the runtime generated, or one of its own. */
    static final String CRITERIA = "criteria.json";

    private static final int MAX_KEY = 64;
    private static final Pattern KEY = Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)*");

    private WorkflowFiles() {}

    static boolean isKey(@Nullable String value) {
        return value != null && value.length() <= MAX_KEY && KEY.matcher(value).matches();
    }

    static String digest(SortedMap<String, String> files) {
        return digest(files, new TreeMap<>());
    }

    /** @param entries the version of each Learning entry that the files name, by its key */
    static String digest(SortedMap<String, String> files, SortedMap<String, Long> entries) {
        try {
            var sha = MessageDigest.getInstance("SHA-256");
            files.forEach((path, text) -> {
                add(sha, path);
                add(sha, text);
            });
            entries.forEach((key, version) -> {
                // No file has an empty path, so an entry is never taken for a file.
                add(sha, "");
                add(sha, key);
                add(sha, version.toString());
            });
            return HexFormat.of().formatHex(sha.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static void add(MessageDigest sha, String value) {
        var bytes = value.getBytes(StandardCharsets.UTF_8);
        sha.update((bytes.length + ":").getBytes(StandardCharsets.UTF_8));
        sha.update(bytes);
    }
}
