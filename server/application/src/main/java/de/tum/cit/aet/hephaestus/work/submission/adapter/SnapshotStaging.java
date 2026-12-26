package de.tum.cit.aet.hephaestus.work.submission.adapter;

import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureFacts;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceExtent;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CitableText;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.SnapshotBoard;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * How a review reads one submitted snapshot, whoever it belongs to: its text with the lines of each element, and its
 * board for practice scripts. The source of a team's work and the source of one member's work stage the same files.
 */
final class SnapshotStaging {
    private static final String CONTEXT_PREFIX = "inputs/context/";

    private SnapshotStaging() {}

    /** @param elements the elements in line order, each with the lines that it takes in the snapshot's text */
    record Snapshot(String key, List<String> limitations, List<Line> elements) {}

    /** One element as it was stored: the lines that hold it and its text. A stored row can lack any of them. */
    record Line(
            @Nullable String elementId,
            @Nullable String text,
            @Nullable Integer firstLine,
            @Nullable Integer lastLine) {}

    /** The board as the {@code team} script kit reads it, each element with its lines in the snapshot's text. */
    static ObjectNode boardJson(ObjectMapper mapper, SnapshotBoard board, Snapshot main) {
        var lines = new HashMap<String, Line>();
        for (var line : main.elements()) {
            @Nullable String id = line.elementId();
            if (id != null) lines.put(id, line);
        }
        var root = mapper.createObjectNode();
        root.put("text", TeamItemSource.SNAPSHOT_PREFIX.substring(CONTEXT_PREFIX.length()) + main.key() + ".txt");
        var elements = root.putArray("elements");
        var ids = new HashSet<String>();
        for (var node : board.elements()) {
            @Nullable Line line = lines.get(node.id());
            @Nullable Integer first = line == null ? null : line.firstLine();
            @Nullable Integer last = line == null ? null : line.lastLine();
            if (first == null || last == null || !ids.add(node.id()))
                throw new ItemCaptureException(
                        ItemCaptureCode.STORED_RECORD_INVALID, "A board element has no stored lines of its own");
            var element = elements.addObject();
            element.put("id", node.id());
            if (node.parent() == null) element.putNull("parent");
            else element.put("parent", node.parent());
            element.put("firstLine", first.intValue());
            element.put("lastLine", last.intValue());
            switch (node) {
                case SnapshotBoard.Section section -> {
                    element.put("kind", "section");
                    element.put("text", section.name());
                }
                case SnapshotBoard.Table table -> {
                    element.put("kind", "table");
                    element.put("rows", table.rows());
                    element.put("columns", table.columns());
                    element.put("headerRow", table.headerRow());
                    element.put("headerColumn", table.headerColumn());
                }
                case SnapshotBoard.Cell cell -> {
                    element.put("kind", "cell");
                    element.put("row", cell.row());
                    element.put("column", cell.column());
                    element.put("text", cell.text());
                }
                case SnapshotBoard.Note note -> {
                    element.put("kind", note.kind());
                    element.put("text", note.text());
                    if (note.cell() == null) element.putNull("cell");
                    else element.put("cell", note.cell());
                    var tables = element.putArray("tables");
                    note.tables().forEach(tables::add);
                }
                case SnapshotBoard.Connector connector -> {
                    element.put("kind", "connector");
                    element.put("text", connector.text());
                    end(element.putObject("from"), connector.from());
                    end(element.putObject("to"), connector.to());
                }
            }
        }
        var limitations = root.putArray("limitations");
        for (var limitation : board.limitations())
            limitations.addObject().put("code", limitation.code()).put("count", limitation.count());
        return root;
    }

    private static void end(ObjectNode written, SnapshotBoard.End end) {
        written.put("end", end.kind().name().toLowerCase(Locale.ROOT));
        if (end.element() != null) written.put("element", end.element());
    }

    /** What the capture of one version stages, source by source. */
    static final class Capture {
        private final String version;
        private final Clock clock;
        private final Map<String, byte[]> files = new LinkedHashMap<>();
        private final Map<SourceKind, SourceCompleteness> completeness = new LinkedHashMap<>();
        private final Map<SourceKind, String> identities = new LinkedHashMap<>();
        private final Map<SourceKind, Instant> observedAt = new LinkedHashMap<>();
        private final Map<SourceKind, SourceContentState> contentStates = new LinkedHashMap<>();
        private final Map<SourceKind, SourceCaptureState> states = new LinkedHashMap<>();
        private final Map<SourceKind, List<String>> limitations = new LinkedHashMap<>();
        private final List<CitableText> texts = new ArrayList<>();
        private final Set<String> derived = new HashSet<>();

        Capture(String version, Clock clock) {
            this.version = version;
            this.clock = clock;
        }

        /**
         * Stages one text per snapshot that has elements. A snapshot without elements has nothing to cite, so a source
         * that may not be empty is unavailable rather than read as empty work.
         */
        void add(SourceKind source, String prefix, List<Snapshot> snapshots) {
            var withElements = snapshots.stream()
                    .filter(snapshot -> !snapshot.elements().isEmpty())
                    .toList();
            if (withElements.isEmpty() && !source.equals(TeamItemSource.SUPPORTING)) {
                states.put(source, new SourceCaptureState.Unavailable(SourceAbsenceReason.EMPTY_NOT_VALID));
                return;
            }
            var codes = new ArrayList<String>();
            for (var snapshot : snapshots) codes.addAll(snapshot.limitations());
            for (var snapshot : withElements) {
                var staged = prefix + snapshot.key() + ".txt";
                var bytes = text(snapshot.elements()).getBytes(StandardCharsets.UTF_8);
                files.put(staged, bytes);
                texts.add(new CitableText(
                        source.value(),
                        staged.substring("inputs/".length()),
                        CitationSide.NEW,
                        null,
                        staged,
                        sha256(bytes)));
            }
            var distinct = codes.stream().distinct().toList();
            completeness.put(source, distinct.isEmpty() ? SourceCompleteness.COMPLETE : SourceCompleteness.PARTIAL);
            if (!distinct.isEmpty()) limitations.put(source, distinct);
            identities.put(source, version);
            observedAt.put(source, clock.instant());
            contentStates.put(source, withElements.isEmpty() ? SourceContentState.EMPTY : SourceContentState.NON_EMPTY);
        }

        /** States what is known of how much of the work the sender put into {@code source}, staged by {@link #add}. */
        void extent(SourceKind source, SourceExtent extent) {
            // An unavailable source holds nothing that an extent could describe.
            if (states.containsKey(source)) return;
            var observed = Objects.requireNonNull(observedAt.get(source), "The source is not staged");
            states.put(
                    source,
                    new SourceCaptureState.Available(
                            Objects.requireNonNull(contentStates.get(source)),
                            Objects.requireNonNull(completeness.get(source)),
                            new SourceCaptureFacts(observed, null, observed, version),
                            limitations.getOrDefault(source, List.of()),
                            extent));
        }

        /** A file derived for practice scripts: it is staged, and no citable text names it. */
        void addDerived(String staged, byte[] bytes) {
            files.put(staged, bytes);
            derived.add(staged);
        }

        CaptureContribution contribution() {
            return new CaptureContribution(
                    files,
                    completeness,
                    identities,
                    observedAt,
                    Map.of(),
                    contentStates,
                    states,
                    Map.of(),
                    null,
                    limitations,
                    List.of(),
                    List.of(),
                    texts,
                    derived);
        }

        /**
         * The snapshot's text for a review: each element's lines where its stored line numbers place them. The
         * submission numbered them without gaps from line 1; any other numbering would move a citation off its element.
         */
        private static String text(List<Line> elements) {
            var text = new StringBuilder();
            int next = 1;
            for (var element : elements) {
                String lines = element.text();
                Integer first = element.firstLine();
                Integer last = element.lastLine();
                if (lines == null
                        || first == null
                        || last == null
                        || first != next
                        || lines.split("\n", -1).length != last - first + 1)
                    throw new ItemCaptureException(
                            ItemCaptureCode.STORED_RECORD_INVALID,
                            "Stored elements do not number their lines without gaps");
                text.append(lines).append('\n');
                next = last + 1;
            }
            return text.toString();
        }

        private static String sha256(byte[] bytes) {
            try {
                return HexFormat.of()
                        .formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException("SHA-256 is a required JDK algorithm", e);
            }
        }
    }
}
