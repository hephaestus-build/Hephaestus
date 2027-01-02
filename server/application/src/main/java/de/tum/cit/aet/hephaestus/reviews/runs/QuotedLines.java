package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import org.eclipse.jgit.patch.Patch;

/**
 * The lines of the quoted file. The read of a change gives the patch of a file under the path of that file, so the lines
 * of such a quote count the patch. Both are 0 when the quote has no line of the file on the side of the entry.
 */
record QuotedLines(int from, int to) {
    private static final Pattern HUNK = Pattern.compile("^@@ -(\\d+)(?:,(\\d+))? \\+(\\d+)(?:,(\\d+))? @@");

    static QuotedLines of(PinnedSources.Entry entry, int from, int to) {
        if (!isPatch(entry)) return new QuotedLines(from, to);
        boolean old = entry.side() == CitationSide.OLD;
        var lines = entry.text().split("\n", -1);
        int next = 0;
        int oldLeft = 0;
        int newLeft = 0;
        int first = 0;
        int last = 0;
        for (int row = 1; row <= Math.min(to, lines.length); row++) {
            var line = lines[row - 1];
            // Inside a hunk every line is content, also one that looks like a header.
            if (oldLeft == 0 && newLeft == 0) {
                var hunk = HUNK.matcher(line);
                if (!hunk.find()) continue;
                next = Integer.parseInt(hunk.group(old ? 1 : 3));
                oldLeft = hunk.group(2) == null ? 1 : Integer.parseInt(hunk.group(2));
                newLeft = hunk.group(4) == null ? 1 : Integer.parseInt(hunk.group(4));
                continue;
            }
            if (line.startsWith("\\")) continue;
            boolean removed = line.startsWith("-");
            boolean added = line.startsWith("+");
            if (!added) oldLeft--;
            if (!removed) newLeft--;
            if (old ? added : removed) continue;
            if (row >= from) {
                if (first == 0) first = next;
                last = next;
            }
            next++;
        }
        return new QuotedLines(first, last);
    }

    /** A file of the repository can hold a patch too, but not one of itself. */
    static boolean isPatch(PinnedSources.Entry entry) {
        if (entry.side() == null || !entry.text().startsWith("diff --git ")) return false;
        var bytes = entry.text().getBytes(StandardCharsets.UTF_8);
        var patch = new Patch();
        patch.parse(bytes, 0, bytes.length);
        if (patch.getFiles().size() != 1) return false;
        var file = patch.getFiles().getFirst();
        return entry.path().equals(file.getNewPath()) || entry.path().equals(file.getOldPath());
    }
}
