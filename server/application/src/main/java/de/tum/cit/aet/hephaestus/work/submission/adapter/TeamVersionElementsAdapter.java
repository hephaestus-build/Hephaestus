package de.tum.cit.aet.hephaestus.work.submission.adapter;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.TeamVersionElements;
import de.tum.cit.aet.hephaestus.work.submission.TeamItemVersionRepository;
import de.tum.cit.aet.hephaestus.work.submission.TeamSnapshotRole;
import de.tum.cit.aet.hephaestus.work.submission.capture.CapturedContents;
import de.tum.cit.aet.hephaestus.work.submission.capture.CapturedVersionFacts;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamVersionElementsAdapter implements TeamVersionElements {
    private final TeamItemVersionRepository versions;
    private final TeamItemSource source;
    private final CapturedWorkSource captured;
    private final CapturedVersionFacts captures;
    private final CapturedContents contents;

    @Override
    public Set<ItemKind> kinds() {
        return Stream.concat(source.kinds().stream(), captured.kinds().stream())
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public boolean supports(ItemRef item) {
        return source.supports(item) || captured.supports(item);
    }

    @Override
    public List<ElementSpan> elements(long workspaceId, long itemId, ItemKind kind, UUID versionId) {
        if (captured.kinds().contains(kind)) return capturedElements(workspaceId, itemId, kind, versionId);
        return versions.findAvailableElements(workspaceId, itemId, kind.value(), versionId).stream()
                .map(element -> new ElementSpan(
                        new SnapshotRef(element.getRole(), element.getSnapshotKey()),
                        element.getElementId(),
                        element.getKind(),
                        element.getLabel(),
                        element.getFirstLine(),
                        element.getLastLine()))
                .toList();
    }

    private List<ElementSpan> capturedElements(long workspaceId, long workId, ItemKind kind, UUID versionId) {
        var snapshot = new SnapshotRef(TeamSnapshotRole.MAIN.name(), CapturedWorkSource.SNAPSHOT_KEY);
        return captures.ofVersions(workspaceId, List.of(versionId), CapturedVersionFacts.Lock.NONE).stream()
                .filter(fact -> fact.available()
                        && fact.workId() == workId
                        && fact.kind().equals(kind.value()))
                .flatMap(fact -> contents.read(workspaceId, fact).stream())
                .flatMap(content -> content.elements().stream())
                .map(numbered -> new ElementSpan(
                        snapshot,
                        numbered.element().id(),
                        numbered.element().kind(),
                        numbered.element().label(),
                        numbered.firstLine(),
                        numbered.lastLine()))
                .toList();
    }

    @Override
    public Optional<SnapshotRef> snapshot(String cited, String path) {
        String prefix;
        TeamSnapshotRole role;
        if (cited.equals(TeamItemSource.ELEMENTS.value()) || cited.equals(CapturedWorkSource.ELEMENTS.value())) {
            prefix = citablePrefix(TeamItemSource.SNAPSHOT_PREFIX);
            role = TeamSnapshotRole.MAIN;
        } else if (cited.equals(TeamItemSource.SUPPORTING.value())) {
            prefix = citablePrefix(TeamItemSource.SUPPORTING_PREFIX);
            role = TeamSnapshotRole.SUPPORTING;
        } else return Optional.empty();
        if (!path.startsWith(prefix) || !path.endsWith(".txt")) return Optional.empty();
        return Optional.of(
                new SnapshotRef(role.name(), path.substring(prefix.length(), path.length() - ".txt".length())));
    }

    private static String citablePrefix(String stagedPrefix) {
        return stagedPrefix.substring("inputs/".length());
    }
}
