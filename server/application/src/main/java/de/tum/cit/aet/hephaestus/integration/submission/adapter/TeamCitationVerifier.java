package de.tum.cit.aet.hephaestus.integration.submission.adapter;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.evidence.ElementAnchor;
import de.tum.cit.aet.hephaestus.integration.core.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.integration.core.spi.CitationCheck;
import de.tum.cit.aet.hephaestus.integration.core.spi.CitationRefusal;
import de.tum.cit.aet.hephaestus.integration.core.spi.CitationToCheck;
import de.tum.cit.aet.hephaestus.integration.core.spi.CitationVerdict;
import de.tum.cit.aet.hephaestus.integration.core.spi.CitationVerifier;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.integration.submission.TeamItemVersionRepository;
import de.tum.cit.aet.hephaestus.integration.submission.TeamItemVersionRepository.ElementLines;
import de.tum.cit.aet.hephaestus.integration.submission.TeamSnapshotRole;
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
 * never from the model.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class TeamCitationVerifier implements CitationVerifier {
    private final TeamItemVersionRepository versions;
    private final TeamItemSource source;

    @Override
    public Set<ItemKind> kinds() {
        return source.kinds();
    }

    @Override
    public CitationVerdict verify(CitationCheck check) {
        var item = check.item();
        Long itemId = item.sourceId();
        if (!source.supports(item) || itemId == null)
            throw new IllegalArgumentException("Unsupported team citation kind");
        if (!check.bases().isEmpty())
            return refused(-1, CandidateRefusal.BASIS_REVISION_UNSUPPORTED, "Team work has no change basis");
        var versionId = versionId(check);
        if (versionId == null)
            return refused(-1, CandidateRefusal.SOURCE_UNAVAILABLE, "The reviewed team version is not available");
        // A candidate without citations names no element; the seal checks the version under its hold.
        if (check.citations().isEmpty()) return new CitationVerdict(List.of(), Map.of());
        var elements = versions.findAvailableElements(
                check.workspaceId(), itemId, item.kind().value(), versionId);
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
                            element.getSnapshotKey(),
                            element.getElementId(),
                            element.getKind(),
                            element.getLabel()));
        }
        return refusals.isEmpty() ? new CitationVerdict(List.of(), anchors) : CitationVerdict.refused(refusals);
    }

    /** The one element whose lines hold the whole cited range, in the snapshot that the citation's path names. */
    private static @Nullable ElementLines element(CitationToCheck citation, List<ElementLines> elements) {
        var snapshot = snapshot(citation);
        if (snapshot == null) return null;
        for (var element : elements) {
            if (element.getRole().equals(snapshot.role().name())
                    && element.getSnapshotKey().equals(snapshot.key())
                    && element.getFirstLine() <= citation.startLine()
                    && citation.endLine() <= element.getLastLine()) return element;
        }
        return null;
    }

    /**
     * Why a citation names no one element, with the elements its range crosses, so a correction can cite one of them. It
     * names at most three, by id and lines, and never their text.
     */
    private static String unresolved(CitationToCheck citation, List<ElementLines> elements) {
        String range = citation.path() + ":" + citation.startLine() + "-" + citation.endLine();
        String unresolved = "The cited lines " + range + " are not within exactly one element";
        var named = snapshot(citation);
        if (named == null) return unresolved;
        CitedSnapshot cited = named;
        var crossed = elements.stream()
                .filter(element -> element.getRole().equals(cited.role().name())
                        && element.getSnapshotKey().equals(cited.key())
                        && element.getFirstLine() <= citation.endLine()
                        && citation.startLine() <= element.getLastLine())
                .toList();
        if (crossed.isEmpty()) return unresolved;
        var listed = crossed.stream()
                .limit(3)
                .map(element -> "[" + element.getElementId() + "] lines " + element.getFirstLine() + "-"
                        + element.getLastLine())
                .collect(Collectors.joining(", "));
        String more = crossed.size() > 3 ? " and " + (crossed.size() - 3) + " more" : "";
        return unresolved + ": they cross " + listed + more;
    }

    private record CitedSnapshot(TeamSnapshotRole role, String key) {}

    /** The snapshot that a citation's source and path name, as the capture staged it. */
    private static @Nullable CitedSnapshot snapshot(CitationToCheck citation) {
        String prefix;
        TeamSnapshotRole role;
        if (citation.source().equals(TeamItemSource.ELEMENTS.value())) {
            prefix = citablePrefix(TeamItemSource.SNAPSHOT_PREFIX);
            role = TeamSnapshotRole.MAIN;
        } else if (citation.source().equals(TeamItemSource.SUPPORTING.value())) {
            prefix = citablePrefix(TeamItemSource.SUPPORTING_PREFIX);
            role = TeamSnapshotRole.SUPPORTING;
        } else return null;
        String path = citation.path();
        if (!path.startsWith(prefix) || !path.endsWith(".txt")) return null;
        return new CitedSnapshot(role, path.substring(prefix.length(), path.length() - ".txt".length()));
    }

    private static String citablePrefix(String stagedPrefix) {
        return stagedPrefix.substring("inputs/".length());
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
