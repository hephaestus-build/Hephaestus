package de.tum.cit.aet.hephaestus.work.integration.submission.adapter;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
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
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemSource;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.integration.submission.TeamItemVersionRepository;
import de.tum.cit.aet.hephaestus.work.integration.submission.TeamItemVersionRepository.SnapshotLine;
import de.tum.cit.aet.hephaestus.work.integration.submission.TeamSnapshotRole;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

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

    /** A snapshot key names a file, so it holds no path separator, dot segment or space. */
    private static final Pattern SNAPSHOT_KEY = Pattern.compile("[a-z0-9][a-z0-9_-]{0,63}");

    private final TeamItemVersionRepository versions;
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
                    texts);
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
