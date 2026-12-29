package de.tum.cit.aet.hephaestus.work.provider.figma;

import static de.tum.cit.aet.hephaestus.work.spi.EvidencePieceDTO.UNAVAILABLE;
import static de.tum.cit.aet.hephaestus.work.spi.EvidenceReader.plain;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.registry.WorkReferences;
import de.tum.cit.aet.hephaestus.work.spi.BoardSectionReader;
import de.tum.cit.aet.hephaestus.work.spi.EvidencePieceDTO;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.SnapshotBoard;
import de.tum.cit.aet.hephaestus.work.submission.capture.CapturedContents;
import de.tum.cit.aet.hephaestus.work.submission.capture.CapturedVersionFacts;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class BoardSections implements BoardSectionReader {
    private final CapturedVersionFacts versions;
    private final CapturedContents contents;
    private final WorkReferences references;

    @Override
    public EvidencePieceDTO section(long workspaceId, long boardId, UUID versionId, String elementId) {
        var capture = versions.ofVersions(workspaceId, List.of(versionId), CapturedVersionFacts.Lock.NONE).stream()
                .filter(v -> v.available()
                        && v.versionId().equals(versionId)
                        && v.workId() == boardId
                        && ItemKind.CAPTURED_BOARD.equals(v.kind()))
                .flatMap(v -> contents.read(workspaceId, v).stream())
                .findFirst()
                .orElse(null);
        if (capture == null
                || capture.board().isEmpty()
                || !(references.submission(new ItemKind(ItemKind.CAPTURED_BOARD), boardId)
                        instanceof ProviderReference.Visible source)) return UNAVAILABLE;
        return excerpt(capture.board().orElseThrow(), source, versionId, elementId, capture.capturedAt());
    }

    static EvidencePieceDTO excerpt(
            SnapshotBoard board,
            ProviderReference.Visible source,
            UUID versionId,
            String elementId,
            Instant capturedAt) {
        var byId = new HashMap<String, SnapshotBoard.Node>();
        for (var node : board.elements())
            if (node.id().length() > 256 || byId.put(node.id(), node) != null) return UNAVAILABLE;
        var selected = byId.get(elementId);
        if (selected == null) return UNAVAILABLE;
        var section = selected;
        var ids = new HashSet<String>();
        while (!(section instanceof SnapshotBoard.Section)) {
            if (!ids.add(section.id()) || ids.size() > 12 || section.parent() == null) return UNAVAILABLE;
            section = byId.get(section.parent());
            if (section == null) return UNAVAILABLE;
        }
        ids.add(section.id());
        for (int pass = 0; pass < 12 && ids.size() < 40; pass++) {
            int before = ids.size();
            for (var node : board.elements()) {
                if (node.parent() != null && ids.contains(node.parent())) ids.add(node.id());
                if (ids.size() >= 40) break;
            }
            if (before == ids.size()) break;
        }
        var result = new ArrayList<EvidencePieceDTO.Node>();
        int budget = 16384;
        for (var node : board.elements()) {
            if (!ids.contains(node.id())) continue;
            if (!node.id().equals(plain(node.id()))) return UNAVAILABLE;
            String kind = switch (node) {
                case SnapshotBoard.Section ignored -> "section";
                case SnapshotBoard.Note n -> n.kind();
                case SnapshotBoard.Table ignored -> "table";
                case SnapshotBoard.Cell ignored -> "cell";
                case SnapshotBoard.Connector ignored -> "connector";
            };
            String text = switch (node) {
                case SnapshotBoard.Section n -> n.name();
                case SnapshotBoard.Note n -> n.text();
                case SnapshotBoard.Table ignored -> "";
                case SnapshotBoard.Cell n -> n.text();
                case SnapshotBoard.Connector n -> n.text();
            };
            if (text.length() > 2048) return UNAVAILABLE;
            String shown = plain(text);
            budget -= shown.length();
            if (budget < 0) return UNAVAILABLE;
            var ref = new ProviderReference.Visible(
                    "AVAILABLE",
                    versionId + "/" + node.id(),
                    kind,
                    source.origin(),
                    new ProviderReference.Noun(kind, kind.equals("sticky") ? "stickies" : kind + "s"),
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    source.asPlace());
            var edge = node instanceof SnapshotBoard.Connector c ? c : null;
            result.add(new EvidencePieceDTO.Node(
                    ref,
                    shown,
                    link(versionId, ids, node.parent()),
                    edge == null ? null : link(versionId, ids, edge.from().element()),
                    edge == null ? null : link(versionId, ids, edge.to().element())));
        }
        return new EvidencePieceDTO.Section(
                "SECTION",
                source,
                versionId.toString(),
                capturedAt,
                List.of(
                        "This excerpt shows up to 40 elements from the submitted section. Colors and votes aren’t available."),
                result,
                versionId + "/" + elementId);
    }

    private static @Nullable String link(UUID versionId, Set<String> ids, @Nullable String id) {
        return id != null && ids.contains(id) ? versionId + "/" + id : null;
    }
}
