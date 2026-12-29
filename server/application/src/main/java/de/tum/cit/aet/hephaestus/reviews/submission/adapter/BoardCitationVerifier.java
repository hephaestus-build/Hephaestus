package de.tum.cit.aet.hephaestus.reviews.submission.adapter;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationToCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerdict;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerifier;
import de.tum.cit.aet.hephaestus.work.evidence.ElementAnchor;
import de.tum.cit.aet.hephaestus.work.spi.BoardElements;
import de.tum.cit.aet.hephaestus.work.spi.BoardElements.ElementSpan;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Names the element that each citation of a board version cites. One citation names one element: a cited
 * range that lies outside every element, or across two, refuses the candidate. The element comes from the stored rows,
 * never from the model. The module that stores boards reads them and names the snapshot that a path cites.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class BoardCitationVerifier implements CitationVerifier {
    private final BoardElements boards;

    @Override
    public Set<ItemKind> kinds() {
        return boards.kinds();
    }

    @Override
    public Function<CitationCheck, CitationVerdict> prepare(ItemRef item, ItemVersion version) {
        Long itemId = item.sourceId();
        if (!boards.supports(item) || itemId == null)
            throw new IllegalArgumentException("Unsupported board citation kind");
        var versionId = versionId(version);
        var elements = versionId == null
                ? List.<ElementSpan>of()
                : boards.elements(item.workspaceId(), itemId, item.kind(), versionId);
        return check -> {
            if (!item.equals(check.item()) || !version.equals(check.version()))
                throw new IllegalArgumentException("The board citation names a different version");
            return verify(check, versionId, elements);
        };
    }

    private CitationVerdict verify(CitationCheck check, @Nullable UUID versionId, List<ElementSpan> elements) {
        if (!check.bases().isEmpty())
            return refused(-1, CandidateRefusal.BASIS_REVISION_UNSUPPORTED, "A board has no change basis");
        if (versionId == null || check.baseVersion() != null)
            return refused(-1, CandidateRefusal.SOURCE_UNAVAILABLE, "The reviewed board version is not available");
        // A candidate without citations names no element; the seal checks the version under its hold.
        if (check.citations().isEmpty()) return new CitationVerdict(List.of(), Map.of());
        if (elements.isEmpty())
            return refused(-1, CandidateRefusal.SOURCE_UNAVAILABLE, "The reviewed board version is not available");
        var refusals = new ArrayList<CitationRefusal>();
        var anchors = new HashMap<Integer, ElementAnchor>();
        for (var citation : check.citations()) {
            var snapshotKey =
                    boards.snapshotKey(citation.source(), citation.path()).orElse(null);
            var element = snapshotKey == null ? null : element(citation, elements);
            if (snapshotKey == null || element == null) {
                refusals.add(new CitationRefusal(
                        citation.index(),
                        CandidateRefusal.CITATION_ELEMENT_UNRESOLVED,
                        unresolved(citation, elements)));
                continue;
            }
            anchors.put(
                    citation.index(),
                    new ElementAnchor(
                            versionId.toString(), snapshotKey, element.elementId(), element.kind(), element.label()));
        }
        return refusals.isEmpty() ? new CitationVerdict(List.of(), anchors) : CitationVerdict.refused(refusals);
    }

    /** The one element whose lines hold the whole cited range. */
    private static @Nullable ElementSpan element(CitationToCheck citation, List<ElementSpan> elements) {
        for (var element : elements) {
            if (element.firstLine() <= citation.startLine() && citation.endLine() <= element.lastLine()) return element;
        }
        return null;
    }

    /**
     * Why a citation names no one element, with the elements its range crosses, so a correction can cite one of them. It
     * names at most three, by id and lines, and never their text.
     */
    private String unresolved(CitationToCheck citation, List<ElementSpan> elements) {
        String range = citation.path() + ":" + citation.startLine() + "-" + citation.endLine();
        String unresolved = "The cited lines " + range + " are not within exactly one element";
        if (boards.snapshotKey(citation.source(), citation.path()).isEmpty()) return unresolved;
        var crossed = elements.stream()
                .filter(element ->
                        element.firstLine() <= citation.endLine() && citation.startLine() <= element.lastLine())
                .toList();
        if (crossed.isEmpty()) return unresolved;
        var listed = crossed.stream()
                .limit(3)
                .map(element -> "[" + element.label() + "] lines " + element.firstLine() + "-" + element.lastLine())
                .collect(Collectors.joining(", "));
        String more = crossed.size() > 3 ? " and " + (crossed.size() - 3) + " more" : "";
        return unresolved + ": they cross " + listed + more;
    }

    /** The pinned version's id, or null if the check names no board version. */
    private static @Nullable UUID versionId(ItemVersion version) {
        if (version.baseVersion() != null) return null;
        try {
            var id = UUID.fromString(version.value());
            return id.toString().equals(version.value()) ? id : null;
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    private static CitationVerdict refused(int index, CandidateRefusal reason, String message) {
        return CitationVerdict.refused(List.of(new CitationRefusal(index, reason, message)));
    }
}
