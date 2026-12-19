package de.tum.cit.aet.hephaestus.reviews.integration.submission.adapter;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.integration.core.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.integration.core.spi.CitationCheck;
import de.tum.cit.aet.hephaestus.reviews.integration.core.spi.CitationRefusal;
import de.tum.cit.aet.hephaestus.reviews.integration.core.spi.CitationToCheck;
import de.tum.cit.aet.hephaestus.reviews.integration.core.spi.CitationVerdict;
import de.tum.cit.aet.hephaestus.reviews.integration.core.spi.CitationVerifier;
import de.tum.cit.aet.hephaestus.work.evidence.ElementAnchor;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamVersionElements;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamVersionElements.ElementSpan;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamVersionElements.SnapshotRef;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Names the element that each citation of a submitted team version cites. One citation names one element: a cited
 * range that lies outside every element, or across two, refuses the candidate. The element comes from the stored rows,
 * never from the model. The module that stores submitted work reads them and names the snapshot that a path cites.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class TeamCitationVerifier implements CitationVerifier {
    private final TeamVersionElements versions;

    @Override
    public Set<ItemKind> kinds() {
        return versions.kinds();
    }

    @Override
    public CitationVerdict verify(CitationCheck check) {
        var item = check.item();
        Long itemId = item.sourceId();
        if (!versions.supports(item) || itemId == null)
            throw new IllegalArgumentException("Unsupported team citation kind");
        if (!check.bases().isEmpty())
            return refused(-1, CandidateRefusal.BASIS_REVISION_UNSUPPORTED, "Team work has no change basis");
        var versionId = versionId(check);
        if (versionId == null)
            return refused(-1, CandidateRefusal.SOURCE_UNAVAILABLE, "The reviewed team version is not available");
        // A candidate without citations names no element; the seal checks the version under its hold.
        if (check.citations().isEmpty()) return new CitationVerdict(List.of(), Map.of());
        var elements = versions.elements(check.workspaceId(), itemId, item.kind(), versionId);
        if (elements.isEmpty())
            return refused(-1, CandidateRefusal.SOURCE_UNAVAILABLE, "The reviewed team version is not available");
        var refusals = new ArrayList<CitationRefusal>();
        var anchors = new HashMap<Integer, ElementAnchor>();
        for (var citation : check.citations()) {
            var element = element(citation, elements);
            if (element == null) {
                refusals.add(new CitationRefusal(
                        citation.index(),
                        CandidateRefusal.CITATION_ELEMENT_UNRESOLVED,
                        unresolved(citation, elements)));
                continue;
            }
            anchors.put(
                    citation.index(),
                    new ElementAnchor(
                            versionId.toString(),
                            element.snapshot().key(),
                            element.elementId(),
                            element.kind(),
                            element.label()));
        }
        return refusals.isEmpty() ? new CitationVerdict(List.of(), anchors) : CitationVerdict.refused(refusals);
    }

    /** The one element whose lines hold the whole cited range, in the snapshot that the citation's path names. */
    private @Nullable ElementSpan element(CitationToCheck citation, List<ElementSpan> elements) {
        var snapshot = versions.snapshot(citation.source(), citation.path()).orElse(null);
        if (snapshot == null) return null;
        for (var element : elements) {
            if (element.snapshot().equals(snapshot)
                    && element.firstLine() <= citation.startLine()
                    && citation.endLine() <= element.lastLine()) return element;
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
        var named = versions.snapshot(citation.source(), citation.path()).orElse(null);
        if (named == null) return unresolved;
        SnapshotRef cited = named;
        var crossed = elements.stream()
                .filter(element -> element.snapshot().equals(cited)
                        && element.firstLine() <= citation.endLine()
                        && citation.startLine() <= element.lastLine())
                .toList();
        if (crossed.isEmpty()) return unresolved;
        var listed = crossed.stream()
                .limit(3)
                .map(element -> "[" + element.elementId() + "] lines " + element.firstLine() + "-" + element.lastLine())
                .collect(Collectors.joining(", "));
        String more = crossed.size() > 3 ? " and " + (crossed.size() - 3) + " more" : "";
        return unresolved + ": they cross " + listed + more;
    }

    /** The pinned version's id, or null if the check names no team version. */
    private static @Nullable UUID versionId(CitationCheck check) {
        if (check.version().baseVersion() != null || check.baseVersion() != null) return null;
        try {
            var id = UUID.fromString(check.version().value());
            return id.toString().equals(check.version().value()) ? id : null;
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    private static CitationVerdict refused(int index, CandidateRefusal reason, String message) {
        return CitationVerdict.refused(List.of(new CitationRefusal(index, reason, message)));
    }
}
