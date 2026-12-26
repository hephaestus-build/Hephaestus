package de.tum.cit.aet.hephaestus.work.submission.adapter;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.CapturedExtent;
import de.tum.cit.aet.hephaestus.work.evidence.SourceExtent;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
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
import de.tum.cit.aet.hephaestus.work.submission.adapter.SnapshotStaging.Snapshot;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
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

        var capture = new SnapshotStaging.Capture(versionId.toString(), clock);
        if (elements) {
            var main = snapshots(lines, TeamSnapshotRole.MAIN);
            if (main.size() != 1)
                throw new ItemCaptureException(
                        ItemCaptureCode.STORED_RECORD_INVALID,
                        "A submitted version has exactly one main snapshot: versionId=" + versionId);
            capture.add(ELEMENTS, SNAPSHOT_PREFIX, main);
            @Nullable String extent = lines.getFirst().getExtent();
            capture.extent(ELEMENTS, SourceExtent.of(extent == null ? null : CapturedExtent.valueOf(extent)));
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
        return versionRecord(mapper, item, sourceId, versionId(pinned.version()), sequence);
    }

    /** One version of submitted work, by its ids and its number. */
    static ObjectNode versionRecord(ObjectMapper mapper, ItemRef item, long sourceId, UUID versionId, String sequence) {
        var record = mapper.createObjectNode();
        record.put("id", Long.toString(item.itemId()));
        record.put("sourceId", Long.toString(sourceId));
        record.put("kind", item.kind().value());
        record.put("versionId", versionId.toString());
        record.put("sequence", Integer.parseInt(sequence));
        return record;
    }

    private static ItemLabel label(ItemRef item) {
        return new ItemLabel(item.itemId(), "Team board", "Team board", "board", null, null, null, null);
    }

    /** A version names its row by the canonical text of its id; any other text names no version. */
    static UUID versionId(ItemVersion version) {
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

    static ItemCaptureException removed() {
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
        return board.map(read -> SnapshotStaging.boardJson(mapper, read, main));
    }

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
                    limitations(first.getLimitations()),
                    rows.stream()
                            .filter(row -> row.getText() != null)
                            .map(row -> new SnapshotStaging.Line(
                                    row.getElementId(), row.getText(), row.getFirstLine(), row.getLastLine()))
                            .toList()));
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
}
