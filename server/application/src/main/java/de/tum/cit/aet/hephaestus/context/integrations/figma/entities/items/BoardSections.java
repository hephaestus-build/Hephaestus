package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import static de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidencePiece.UNAVAILABLE;
import static de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidenceReader.plain;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.BoardSectionReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidencePiece;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SnapshotBoard;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.CapturedContents;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.CapturedVersionFacts;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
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
    private final ItemOrigins.References references;

    @Override
    public EvidencePiece section(long workspaceId, long boardId, UUID versionId, String elementId) {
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
                || !(BoardSectionReader.reference(references, boardId) instanceof ProviderReference.Visible source))
            return UNAVAILABLE;
        return excerpt(capture.board().orElseThrow(), source, versionId, elementId, capture.capturedAt());
    }

    static EvidencePiece excerpt(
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
        // Reserve the citation and its parents first. An oversized neighbor must not hide the cited note.
        var shown = new HashMap<String, String>();
        int budget = 16384;
        for (var id : ids) {
            var words = display(Objects.requireNonNull(byId.get(id)));
            if (words == null || words.length() > budget) return UNAVAILABLE;
            shown.put(id, words);
            budget -= words.length();
        }
        // The index requires parents before children. Only follow a parent included in this excerpt.
        boolean omitted = false;
        for (var node : board.elements()) {
            if (ids.contains(node.id()) || node.parent() == null || !ids.contains(node.parent())) continue;
            var words = ids.size() >= 40 ? null : display(node);
            if (words == null || words.length() > budget) {
                omitted = true;
                continue;
            }
            shown.put(node.id(), words);
            ids.add(node.id());
            budget -= words.length();
        }
        var result = new ArrayList<EvidencePiece.Node>();
        for (var node : board.elements()) {
            var words = shown.get(node.id());
            if (words == null) continue;
            String kind = switch (node) {
                case SnapshotBoard.Section ignored -> "section";
                case SnapshotBoard.Note n -> n.kind();
                case SnapshotBoard.Table ignored -> "table";
                case SnapshotBoard.Cell ignored -> "cell";
                case SnapshotBoard.Connector ignored -> "connector";
            };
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
            result.add(new EvidencePiece.Node(
                    ref,
                    words,
                    link(versionId, ids, node.parent()),
                    edge == null ? null : link(versionId, ids, edge.from().element()),
                    edge == null ? null : link(versionId, ids, edge.to().element())));
        }
        return new EvidencePiece.Section(
                "SECTION",
                source,
                versionId.toString(),
                capturedAt,
                omitted
                        ? List.of("Some elements of this submitted section are omitted. Colors and votes aren’t"
                                + " available.")
                        : List.of("This excerpt shows the submitted section. Colors and votes aren’t available."),
                result,
                versionId + "/" + elementId);
    }

    private static @Nullable String display(SnapshotBoard.Node node) {
        if (!node.id().equals(plain(node.id()))) return null;
        String text = switch (node) {
            case SnapshotBoard.Section n -> n.name();
            case SnapshotBoard.Note n -> n.text();
            case SnapshotBoard.Table ignored -> "";
            case SnapshotBoard.Cell n -> n.text();
            case SnapshotBoard.Connector n -> n.text();
        };
        if (text.length() > 2048) return null;
        var shown = plain(text);
        return shown.length() <= 2048 ? shown : null;
    }

    private static @Nullable String link(UUID versionId, Set<String> ids, @Nullable String id) {
        return id != null && ids.contains(id) ? versionId + "/" + id : null;
    }
}
