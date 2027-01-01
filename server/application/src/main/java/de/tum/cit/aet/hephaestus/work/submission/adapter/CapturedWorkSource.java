package de.tum.cit.aet.hephaestus.work.submission.adapter;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.SourceExtent;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.work.spi.ItemReadRule;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemSource;
import de.tum.cit.aet.hephaestus.work.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.SnapshotIndex;
import de.tum.cit.aet.hephaestus.work.submission.adapter.SnapshotStaging.Snapshot;
import de.tum.cit.aet.hephaestus.work.submission.capture.CapturedContents;
import de.tum.cit.aet.hephaestus.work.submission.capture.CapturedVersionFacts;
import java.time.Clock;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The source of the boards that members sent, as this server stores them (ADR 0165). It reads stored rows only, and
 * never the tool that the work came from. A review pins one captured version by its id, and every refusal of a version
 * is {@link ItemCaptureCode#ITEM_REMOVED}.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class CapturedWorkSource implements ItemSource, ItemSourceAccess {
    private static final ItemReadRule READS =
            new ItemReadRule(Map.of(CapturedBoardDescriptor.BOARD, ItemReadRule.Kind.BOARD));

    /** The captured version, as the server's projection of its elements. */
    public static final SourceKind ELEMENTS = new SourceKind("design.work.elements");

    /** The same submitted elements as the common design read. */
    public static final SourceKind CONTENT = new SourceKind("design.content");

    /** Where the board's text is staged; the path without {@code inputs/} is the one that a citation names. */
    static final String SNAPSHOT_PREFIX = "inputs/context/snapshot/";

    /**
     * The board as typed records, derived for practice scripts: a script reads it, a review session is not required to,
     * and a citation names the board's text instead. Each element names its lines in that text.
     */
    public static final String BOARD_PATH = "inputs/context/board.json";

    /** The name of the one text and of its key in a citation. */
    static final String SNAPSHOT_KEY = "main";

    private final CapturedVersionFacts facts;
    private final CapturedContents contents;
    private final ObjectMapper mapper;
    private final Clock clock;

    @Override
    public Set<ItemKind> kinds() {
        return READS.kinds();
    }

    /**
     * Whether the board has this use and still stands. The reader's check decides which person may read it: a member who
     * presents its key.
     */
    @Override
    public boolean permits(ItemRef item, SourceUsePurpose purpose) {
        var refusal = READS.boardRefusal(item, purpose);
        if (refusal.isPresent()) return false;
        Long sourceId = facts.boardId(item).orElse(null);
        if (sourceId == null) return false;
        var standing = facts.ofWorks(item.workspaceId(), List.of(sourceId)).stream()
                .map(CapturedVersionFacts.Fact::kind)
                .collect(Collectors.toSet());
        return READS.decide(new ItemReadRule.Board(item, purpose, standing)).allowed();
    }

    @Override
    public boolean supports(ItemRef item) {
        return READS.shape(item, ItemReadRule.Kind.BOARD).isEmpty();
    }

    /** A fixed label: a title is content, and a label can be read by staff. */
    @Override
    public Map<Long, ItemLabel> labels(long workspaceId, Collection<ItemRef> items) {
        var labels = new LinkedHashMap<Long, ItemLabel>();
        for (var item : items) {
            if (item.workspaceId() == workspaceId && supports(item)) labels.put(item.itemId(), label(item));
        }
        return Map.copyOf(labels);
    }

    @Override
    public ItemSnapshot pin(ItemRef item, @Nullable ItemVersion requested) {
        if (requested == null) throw removed();
        var version = available(item, versionId(requested));
        return new ItemSnapshot(
                item,
                new ItemVersion(version.versionId().toString(), null),
                null,
                Map.of(
                        "sequence",
                        Integer.toString(version.sequence()),
                        "kind",
                        item.kind().value()),
                List.of(),
                label(item));
    }

    @Override
    public CaptureContribution capture(ItemSnapshot pinned, CaptureRequest request) {
        var item = pinned.item();
        if (!supports(item) || pinned.integration() != null)
            throw new ItemCaptureException(
                    ItemCaptureCode.ITEM_NOT_VISIBLE, "Captured work source does not match the pinned item");
        if (!request.sources().contains(ELEMENTS)) return CaptureContribution.empty();
        var version = available(item, versionId(pinned.version()));
        var content = contents.read(item.workspaceId(), version).orElseThrow(CapturedWorkSource::removed);
        var main = new Snapshot(
                SNAPSHOT_KEY,
                content.limitations().stream()
                        .map(SnapshotIndex.Limitation::code)
                        .toList(),
                content.elements().stream()
                        .map(numbered -> new SnapshotStaging.Line(
                                numbered.element().id(), numbered.text(), numbered.firstLine(), numbered.lastLine()))
                        .toList());
        var capture = new SnapshotStaging.Capture(version.versionId().toString(), clock);
        capture.add(ELEMENTS, SNAPSHOT_PREFIX, List.of(main));
        capture.extent(ELEMENTS, SourceExtent.of(content.extent()));
        content.board()
                .map(board -> SnapshotStaging.boardJson(mapper, board, main))
                .ifPresent(board -> capture.addDerived(BOARD_PATH, mapper.writeValueAsBytes(board)));
        return capture.contribution();
    }

    /** The item contract record, from the pin alone: it names the version and holds none of its content. */
    @Override
    public JsonNode record(ItemSnapshot pinned, Map<String, byte[]> capturedFiles) {
        var item = pinned.item();
        Long sourceId = facts.boardId(item).orElse(null);
        String sequence = pinned.state().get("sequence");
        if (!supports(item) || sourceId == null || pinned.integration() != null || sequence == null)
            throw new ItemCaptureException(
                    ItemCaptureCode.ITEM_NOT_VISIBLE, "Captured work does not match the pinned item");
        var record = mapper.createObjectNode();
        record.put("id", Long.toString(item.itemId()));
        record.put("sourceId", Long.toString(sourceId));
        record.put("kind", item.kind().value());
        record.put("versionId", versionId(pinned.version()).toString());
        record.put("sequence", Integer.parseInt(sequence));
        return record;
    }

    private CapturedVersionFacts.Fact available(ItemRef item, UUID versionId) {
        Long sourceId = facts.boardId(item).orElse(null);
        if (!supports(item) || sourceId == null) throw removed();
        return facts.ofVersions(item.workspaceId(), List.of(versionId), CapturedVersionFacts.Lock.NONE).stream()
                .filter(fact -> fact.available()
                        && fact.workId() == sourceId
                        && fact.kind().equals(item.kind().value()))
                .findFirst()
                .orElseThrow(CapturedWorkSource::removed);
    }

    private static ItemLabel label(ItemRef item) {
        return new ItemLabel(item.itemId(), "Board", "Board", "board", null, null, null, null);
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
}
