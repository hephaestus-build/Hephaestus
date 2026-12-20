package de.tum.cit.aet.hephaestus.work.submission.adapter;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CitableText;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemSource;
import de.tum.cit.aet.hephaestus.work.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.SnapshotBoard;
import de.tum.cit.aet.hephaestus.work.spi.SnapshotIndexer;
import de.tum.cit.aet.hephaestus.work.spi.SnapshotRefusedException;
import de.tum.cit.aet.hephaestus.work.submission.TeamItemVersionRepository;
import de.tum.cit.aet.hephaestus.work.submission.TeamItemVersionRepository.SnapshotLine;
import de.tum.cit.aet.hephaestus.work.submission.TeamSnapshotRole;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The source of every team item: the versions that a team submitted, as this server stores them (ADR 0165). It reads
 * stored rows only, and never the tool that the work came from or its live link.
 *
 * <p>A review pins one submitted version by its id. Every refusal is {@link ItemCaptureCode#ITEM_REMOVED}: a version
 * that ended, one of another item, kind or workspace, a removed item or team, and no version at all. The item has no
 * current version of its own: a later version does not replace the one that a review pinned.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class TeamItemSource implements ItemSource, ItemSourceAccess {
    /** The main snapshot of the pinned version, as the server's projection of its elements. */
    public static final SourceKind ELEMENTS = new SourceKind("team.work.elements");

    /** The supporting snapshots of the pinned version. */
    public static final SourceKind SUPPORTING = new SourceKind("team.work.supporting");

    /** Where the main snapshot's text is staged; the path without {@code inputs/} is the one that a citation names. */
    public static final String SNAPSHOT_PREFIX = "inputs/context/snapshot/";

    public static final String SUPPORTING_PREFIX = "inputs/context/supporting/";

    /**
     * The main snapshot's board as typed records, derived for practice scripts: a script reads it, a review session is
     * not required to, and a citation names the snapshot's text instead. Each element names its lines in that text.
     */
    public static final String BOARD_PATH = "inputs/context/board.json";

    private static final String CONTEXT_PREFIX = "inputs/context/";

    /** A snapshot key names a file, so it holds no path separator, dot segment or space. */
    private static final Pattern SNAPSHOT_KEY = Pattern.compile("[a-z0-9][a-z0-9_-]{0,63}");

    private final TeamItemVersionRepository versions;
    private final List<SnapshotIndexer> indexers;
    private final ObjectMapper mapper;
    private final Clock clock;

    @Override
    public Set<ItemKind> kinds() {
        return Set.of(TeamBoardDescriptor.BOARD);
    }

    /**
     * Whether the team item still stands. Which person may read it is the reader's check: a current member of the team.
     */
    @Override
    public boolean permits(ItemRef item, SourceUsePurpose purpose) {
        Long sourceId = item.sourceId();
        return supports(item)
                && sourceId != null
                && versions.findStandingItemKind(item.workspaceId(), sourceId)
                        .filter(item.kind().value()::equals)
                        .isPresent();
    }

    @Override
    public boolean supports(ItemRef item) {
        return kinds().contains(item.kind()) && item.sourceId() != null && item.parentId() == null;
    }

    /** A fixed label: a version's title is submitted content, and a label outlives the version. */
    @Override
    public Map<Long, ItemLabel> labels(long workspaceId, Collection<ItemRef> items) {
        var labels = new LinkedHashMap<Long, ItemLabel>();
        for (var item : items) {
            if (item.workspaceId() == workspaceId && supports(item)) labels.put(item.itemId(), label(item));
        }
        return Map.copyOf(labels);
    }

    /** A plain read: no transaction of its own and no lock. The review's own holds check the version again. */
    @Override
    public ItemSnapshot pin(ItemRef item, @Nullable ItemVersion requested) {
        Long sourceId = item.sourceId();
        if (!supports(item) || sourceId == null || requested == null) throw removed();
        var versionId = versionId(requested);
        int sequence = versions.findAvailableSequence(
                        item.workspaceId(), sourceId, item.kind().value(), versionId)
                .orElseThrow(TeamItemSource::removed);
        return new ItemSnapshot(
                item,
                new ItemVersion(versionId.toString(), null),
                null,
                Map.of(
                        "sequence",
                        Integer.toString(sequence),
                        "kind",
                        item.kind().value()),
                List.of(),
                label(item));
    }

    @Override
    public CaptureContribution capture(ItemSnapshot pinned, CaptureRequest request) {
        var item = pinned.item();
        Long sourceId = item.sourceId();
        if (!supports(item) || sourceId == null || pinned.integration() != null)
            throw new ItemCaptureException(
                    ItemCaptureCode.ITEM_NOT_VISIBLE, "Team work source does not match the pinned item");
        boolean elements = request.sources().contains(ELEMENTS);
        boolean supporting = request.sources().contains(SUPPORTING);
        if (!elements && !supporting) return CaptureContribution.empty();
        var versionId = versionId(pinned.version());
        var lines = versions.findAvailableSnapshotLines(
                item.workspaceId(), sourceId, item.kind().value(), versionId);
        if (lines.isEmpty()) throw removed();

        var capture = new Capture(versionId.toString(), clock);
        if (elements) {
            var main = snapshots(lines, TeamSnapshotRole.MAIN);
            if (main.size() != 1)
                throw new ItemCaptureException(
                        ItemCaptureCode.STORED_RECORD_INVALID,
                        "A submitted version has exactly one main snapshot: versionId=" + versionId);
            capture.add(ELEMENTS, SNAPSHOT_PREFIX, main);
            var snapshot = main.getFirst();
            if (!snapshot.elements().isEmpty())
                board(item, sourceId, versionId, snapshot)
                        .ifPresent(board -> capture.addDerived(BOARD_PATH, mapper.writeValueAsBytes(board)));
        }
        if (supporting) capture.add(SUPPORTING, SUPPORTING_PREFIX, snapshots(lines, TeamSnapshotRole.SUPPORTING));
        return capture.contribution();
    }

    /** The item contract record, from the pin alone: it names the version and holds none of its content. */
    @Override
    public JsonNode record(ItemSnapshot pinned, Map<String, byte[]> capturedFiles) {
        var item = pinned.item();
        Long sourceId = item.sourceId();
        String sequence = pinned.state().get("sequence");
        if (!supports(item) || sourceId == null || pinned.integration() != null || sequence == null)
            throw new ItemCaptureException(
                    ItemCaptureCode.ITEM_NOT_VISIBLE, "Captured team work does not match the pinned item");
        var record = mapper.createObjectNode();
        record.put("id", Long.toString(item.itemId()));
        record.put("sourceId", sourceId.toString());
        record.put("kind", item.kind().value());
        record.put("versionId", versionId(pinned.version()).toString());
        record.put("sequence", Integer.parseInt(sequence));
        return record;
    }

    private static ItemLabel label(ItemRef item) {
        return new ItemLabel(item.itemId(), "Team board", "Team board", "board", null, null, null, null);
    }

    /** A version names its row by the canonical text of its id; any other text names no version. */
    private static UUID versionId(ItemVersion version) {
        UUID id;
        try {
            id = UUID.fromString(version.value());
        } catch (IllegalArgumentException malformed) {
            throw new ItemCaptureException(
                    ItemCaptureCode.ITEM_REMOVED, "The submitted version is not available", malformed);
        }
        if (!id.toString().equals(version.value()) || version.baseVersion() != null) throw removed();
        return id;
    }

    private static ItemCaptureException removed() {
        return new ItemCaptureException(ItemCaptureCode.ITEM_REMOVED, "The submitted version is not available");
    }

    /**
     * The main snapshot's board, from the indexer of its normalizer. Empty when that indexer gives no board, or no longer
     * reads the stored document: the review still reads the text, and a script that needs the board reads none.
     */
    private Optional<ObjectNode> board(ItemRef item, long sourceId, UUID versionId, Snapshot main) {
        var document = versions.findAvailableMainDocument(
                item.workspaceId(), sourceId, item.kind().value(), versionId);
        if (document.isEmpty()) return Optional.empty();
        String normalizer =
                document.get().getNormalizerId() + "/" + document.get().getNormalizerVersion();
        Optional<SnapshotBoard> board;
        try {
            board = indexers.stream()
                    .filter(indexer -> indexer.normalizer().equals(normalizer)
                            && indexer.kinds().contains(item.kind()))
                    .findFirst()
                    .flatMap(indexer -> indexer.board(document.get().getDocument()));
        } catch (SnapshotRefusedException refused) {
            return Optional.empty();
        }
        return board.map(read -> boardJson(read, main));
    }

    /** The board as the {@code team} script kit reads it, each element with its lines in the snapshot's text. */
    private ObjectNode boardJson(SnapshotBoard board, Snapshot main) {
        var lines = new HashMap<String, SnapshotLine>();
        for (var line : main.elements()) {
            @Nullable String id = line.getElementId();
            if (id != null) lines.put(id, line);
        }
        var root = mapper.createObjectNode();
        root.put("text", SNAPSHOT_PREFIX.substring(CONTEXT_PREFIX.length()) + main.key() + ".txt");
        var elements = root.putArray("elements");
        var ids = new HashSet<String>();
        for (var node : board.elements()) {
            @Nullable SnapshotLine line = lines.get(node.id());
            @Nullable Integer first = line == null ? null : line.getFirstLine();
            @Nullable Integer last = line == null ? null : line.getLastLine();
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

    private record Snapshot(String key, TeamSnapshotRole role, List<String> limitations, List<SnapshotLine> elements) {}

    /** The rows of the snapshots of one role, grouped by snapshot in key order, each with its elements in line order. */
    private List<Snapshot> snapshots(List<SnapshotLine> lines, TeamSnapshotRole role) {
        var grouped = new LinkedHashMap<String, List<SnapshotLine>>();
        for (var line : lines) {
            if (!role.name().equals(line.getRole())) continue;
            grouped.computeIfAbsent(line.getSnapshotKey(), key -> new ArrayList<>())
                    .add(line);
        }
        var snapshots = new ArrayList<Snapshot>(grouped.size());
        grouped.forEach((key, rows) -> {
            if (!SNAPSHOT_KEY.matcher(key).matches())
                throw new ItemCaptureException(
                        ItemCaptureCode.STORED_RECORD_INVALID, "A snapshot key cannot name a file");
            var first = rows.getFirst();
            snapshots.add(new Snapshot(
                    key,
                    role,
                    limitations(first.getLimitations()),
                    rows.stream().filter(row -> row.getText() != null).toList()));
        });
        return snapshots;
    }

    /** The codes of what the capture did not hold, stored as {@code [{"code": …, "count": …}]}. */
    private List<String> limitations(String stored) {
        try {
            var stated = mapper.readTree(stored);
            if (!stated.isArray())
                throw new ItemCaptureException(
                        ItemCaptureCode.STORED_RECORD_INVALID, "Stored limitations are not a list");
            var codes = new ArrayList<String>();
            for (var limitation : stated) {
                var code = limitation.path("code");
                if (!code.isString() || code.asString().isBlank())
                    throw new ItemCaptureException(
                            ItemCaptureCode.STORED_RECORD_INVALID, "A stored limitation has no code");
                codes.add(code.asString());
            }
            return List.copyOf(codes);
        } catch (JacksonException failure) {
            throw new ItemCaptureException(
                    ItemCaptureCode.STORED_RECORD_INVALID, "Stored limitations are invalid", failure);
        }
    }

    /** What the capture of one version stages, source by source. */
    private static final class Capture {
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

        private Capture(String version, Clock clock) {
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
            if (withElements.isEmpty() && source.equals(ELEMENTS)) {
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

        /** A file of {@link #ELEMENTS} derived for practice scripts: it is staged, and no citable text names it. */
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
        private static String text(List<SnapshotLine> elements) {
            var text = new StringBuilder();
            int next = 1;
            for (var element : elements) {
                String lines = element.getText();
                Integer first = element.getFirstLine();
                Integer last = element.getLastLine();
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
