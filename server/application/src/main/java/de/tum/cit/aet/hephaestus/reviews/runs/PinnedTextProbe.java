package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.CapturedTextProbe;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Whether the code that an earlier problem quoted is still in the change that a run could read. A pin holds the patch of
 * each changed file, and the whole new text of the file. So a quote is gone only when the pin holds the complete change,
 * the change still touches the cited file, and no new text of a changed file holds the quote. Code that moved to another
 * changed file is still there. Everything else is unknown: a file that the change no longer touches, a removed line, a
 * header of a patch, and a source that is not a change.
 *
 * <p>Blanks at the start and the end of a line do not count, so a line with another indentation is still there.
 */
final class PinnedTextProbe implements CapturedTextProbe {
    private final List<Held> held;
    private final Map<String, String> texts = new HashMap<>();

    /** @param whole whether the section of the entry is complete */
    private record Held(SourceOperations.Entry entry, boolean patch, boolean whole) {}

    /** Call it before the locks of the run: it parses each patch of the change. */
    PinnedTextProbe(List<SourceOperations.Section> sections) {
        this.held = sections.stream()
                .flatMap(section -> section.entries().stream()
                        .map(entry -> new Held(
                                entry,
                                QuotedLines.isPatch(PinnedSources.Entry.of(entry)),
                                section.status().equals("complete"))))
                .toList();
    }

    @Override
    public Presence presence(EvidenceCitation cited) {
        if (cited.side() != CitationSide.NEW || !namesEachLine(cited)) return Presence.UNKNOWN;
        var ofKind = held.stream()
                .filter(each -> each.entry().kind().equals(cited.sourceKind()))
                .toList();
        var patches = ofKind.stream().filter(Held::patch).toList();
        if (!patches.stream().allMatch(Held::whole)
                || patches.stream().noneMatch(patch -> patch.entry().path().equals(cited.path())))
            return Presence.UNKNOWN;
        var files = ofKind.stream()
                .filter(each -> !each.patch())
                .map(Held::entry)
                .filter(file -> file.side() == CitationSide.NEW)
                .toList();
        // A deleted file has no new text. Every other changed file needs one, because the code can be there now.
        if (!patches.stream()
                .map(Held::entry)
                .filter(patch -> patch.side() == CitationSide.NEW)
                .allMatch(patch -> files.stream().anyMatch(file -> file.path().equals(patch.path()))))
            return Presence.UNKNOWN;
        var quote = trimmed(cited.quote());
        // The quote of an added line can come from the patch, with its sign.
        var added = trimmed(cited.quote()
                .lines()
                .map(line -> line.startsWith("+") ? line.substring(1) : line)
                .collect(Collectors.joining("\n")));
        if (quote.isBlank() || added.isBlank()) return Presence.UNKNOWN;
        return files.stream()
                        .map(file -> texts.computeIfAbsent(file.source(), ignored -> trimmed(file.text())))
                        .anyMatch(text -> text.contains(quote) || text.contains(added))
                ? Presence.PRESENT
                : Presence.GONE;
    }

    /** A citation counts the lines of the new file. A quote with a removed line or a header has more lines than that. */
    private static boolean namesEachLine(EvidenceCitation cited) {
        return cited.startLine() > 0
                && cited.quote().lines().count() == cited.endLine() - cited.startLine() + 1L
                && cited.quote().lines().noneMatch(line -> line.startsWith("@@"));
    }

    private static String trimmed(String text) {
        return text.lines().map(String::strip).collect(Collectors.joining("\n"));
    }
}
