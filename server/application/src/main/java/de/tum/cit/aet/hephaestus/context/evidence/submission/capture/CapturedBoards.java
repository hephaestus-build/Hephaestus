package de.tum.cit.aet.hephaestus.context.evidence.submission.capture;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.Boards;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SnapshotIndex;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class CapturedBoards implements Boards {
    private final CapturedWorkRepository captures;
    private final CapturedVersionFacts facts;
    private final CapturedContents contents;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hold(long workspaceId, long boardId) {
        return captures.hold(workspaceId, boardId).isPresent();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean tryHold(long workspaceId, long boardId) {
        return captures.tryHold(workspaceId, boardId).isPresent();
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, String> labels(long workspaceId, UUID versionId, Collection<String> elementIds) {
        if (elementIds.isEmpty()) return Map.of();
        var wanted = Set.copyOf(elementIds);
        return facts.ofVersions(workspaceId, List.of(versionId), CapturedVersionFacts.Lock.NONE).stream()
                .flatMap(version -> contents.read(workspaceId, version).stream())
                .flatMap(content -> content.elements().stream())
                .map(numbered -> numbered.element())
                .filter(element -> wanted.contains(element.id()))
                .collect(Collectors.toUnmodifiableMap(
                        SnapshotIndex.Element::id, SnapshotIndex.Element::label, (first, second) -> first));
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> leftOut(long workspaceId, UUID versionId) {
        return facts.ofVersions(workspaceId, List.of(versionId), CapturedVersionFacts.Lock.NONE).stream()
                .flatMap(version -> contents.read(workspaceId, version).stream())
                .flatMap(content -> content.limitations().stream())
                .map(SnapshotIndex.Limitation::code)
                .toList();
    }
}
