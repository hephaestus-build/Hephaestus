package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The one line that tells a reader what a capture left out, such as "Hidden layers and images were not read." Hephaestus
 * says it, never the model. Only this class puts a limitation code in the words of a result's reader.
 *
 * <p>Words that their author refuses to AI processing ({@link SourceCaptureState.Available#WORDS_LEFT_OUT}) share their
 * words with messages that are missing for another reason, so the line never shows that a person made a choice.
 */
final class NotReadLine {
    private static final String MESSAGES = "some messages";
    private static final String FILES = "some files";

    /** Left out for certain. Each value is plural, because the line says "were". */
    private static final Map<String, String> NOT_READ = Map.ofEntries(
            Map.entry("HIDDEN", "hidden layers"),
            Map.entry("EXCLUDED", "items left out before submission"),
            Map.entry("IMAGE", "images"),
            Map.entry("MEDIA", "videos"),
            Map.entry("EMBED", "embeds"),
            Map.entry("WIDGET", "widgets"),
            Map.entry("DRAWING", "drawings"),
            Map.entry("STAMP", "stamps"),
            Map.entry("NOT_PLACED", "the table cells of some notes"),
            Map.entry("NOT_CAPTURED", "some items"),
            Map.entry(SourceCaptureState.Available.WORDS_LEFT_OUT, MESSAGES),
            Map.entry("THREAD_NOT_STORED_WHOLE", MESSAGES),
            Map.entry("COMMENTS_NOT_READ_WHOLE", MESSAGES),
            Map.entry("NOTE_NOT_STORED", MESSAGES),
            Map.entry("INTERNAL_NOTE", MESSAGES),
            Map.entry("RETAINED_TITLE_UNKNOWN", "some details of the work"),
            Map.entry("RETAINED_BODY_UNKNOWN", "some details of the work"),
            Map.entry("CHECK_RUNS_NOT_OBSERVED", "the check results"),
            Map.entry("CHECK_RUNS_INCOMPLETE", "some check results"),
            Map.entry("CHANGED_FILE_NOT_CAPTURED", "some changed files"),
            Map.entry("SUBMODULE_EXCLUDED", "submodules"),
            Map.entry("UNSAFE_PATH_EXCLUDED", FILES),
            Map.entry("SCAN_PATH_UNAVAILABLE", FILES));

    /** The capture could not prove that it read everything, which does not show that something is missing. */
    private static final Map<String, String> NOT_PROVEN = Map.of(
            "DISCUSSION_NOT_READ_WHOLE", MESSAGES,
            "COMMENT_COUNT_UNKNOWN", MESSAGES,
            "LINKED_WORK_NOT_PROVEN_COMPLETE", "some linked work");

    private NotReadLine() {}

    /**
     * @param partial the limitation codes of each source that was captured only in part. A source without a code, or
     *     with a code that has no words here, reads as a part of the work.
     * @return the line, or null when no source was captured in part
     */
    static @Nullable String of(Collection<List<String>> partial) {
        if (partial.isEmpty()) return null;
        var notRead = new LinkedHashSet<String>();
        var notProven = new LinkedHashSet<String>();
        boolean other = false;
        for (var codes : partial) {
            other |= codes.isEmpty();
            for (var code : codes) {
                var certain = NOT_READ.get(code);
                var unproven = NOT_PROVEN.get(code);
                if (certain != null) notRead.add(certain);
                else if (unproven != null) notProven.add(unproven);
                else other = true;
            }
        }
        notProven.removeAll(notRead);
        var lines = new ArrayList<String>();
        if (other && notRead.isEmpty()) lines.add("Part of the work was not read.");
        else if (other) notRead.add("other parts of the work");
        if (!notRead.isEmpty()) lines.add(sentence(notRead, "were not read"));
        if (!notProven.isEmpty()) lines.add(sentence(notProven, "may not have been read"));
        return String.join(" ", lines);
    }

    private static String sentence(Collection<String> kinds, String verb) {
        var all = List.copyOf(kinds);
        var listed = all.size() == 1
                ? all.getFirst()
                : String.join(", ", all.subList(0, all.size() - 1)) + " and " + all.getLast();
        return listed.substring(0, 1).toUpperCase(Locale.ROOT) + listed.substring(1) + " " + verb + ".";
    }
}
