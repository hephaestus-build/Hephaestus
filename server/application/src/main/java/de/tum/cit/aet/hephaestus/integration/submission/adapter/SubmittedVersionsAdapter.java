package de.tum.cit.aet.hephaestus.integration.submission.adapter;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubmittedSnapshots;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.integration.submission.TeamItemVersionRepository;
import de.tum.cit.aet.hephaestus.integration.submission.TeamItemVersionRepository.VersionItem;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SubmittedVersionsAdapter implements SubmittedVersions, SubmittedSnapshots {
    private final TeamItemVersionRepository versions;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public State hold(long workspaceId, Ref ref) {
        // The lock is its own statement: a read joined to it could answer from a snapshot taken before the wait.
        versions.lockForShare(workspaceId, ref.versionId());
        return read(workspaceId, List.of(ref)).getOrDefault(ref, State.UNKNOWN);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdAll(long workspaceId, UUID teamId, Collection<UUID> versionIds) {
        if (!versionIds.isEmpty()) versions.lockOfTeamForShare(workspaceId, teamId, versionIds);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockWorkspace(long workspaceId) {
        versions.lockWorkspace(workspaceId);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Ref, State> states(long workspaceId, Collection<Ref> refs) {
        return read(workspaceId, refs);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, Element> elements(long workspaceId, Ref version, Collection<String> elementIds) {
        if (elementIds.isEmpty()) return Map.of();
        return versions
                .findAvailableMainElements(
                        workspaceId, version.teamItemId(), version.versionId(), Set.copyOf(elementIds))
                .stream()
                .collect(Collectors.toUnmodifiableMap(
                        TeamItemVersionRepository.ElementText::getElementId,
                        row -> new Element(
                                row.getElementId(),
                                row.getKind(),
                                row.getLabel(),
                                List.of(row.getText().split("\n", -1)))));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Ref, String> titles(long workspaceId, Collection<Ref> refs) {
        if (refs.isEmpty()) return Map.of();
        return only(
                refs,
                versions.findAvailableTitles(workspaceId, versionIds(refs)).stream()
                        .map(row -> Map.entry(new Ref(row.getItemId(), row.getVersionId()), row.getTitle())));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Ref, Integer> numbers(long workspaceId, Collection<Ref> refs) {
        if (refs.isEmpty()) return Map.of();
        return only(
                refs,
                versions.findNumbers(workspaceId, versionIds(refs)).stream()
                        .map(row -> Map.entry(new Ref(row.getItemId(), row.getVersionId()), row.getNumber())));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<SnapshotRef, UUID> ids(long workspaceId, Collection<SnapshotRef> refs) {
        if (refs.isEmpty()) return Map.of();
        return only(
                refs,
                versions
                        .findSnapshotIds(
                                workspaceId,
                                refs.stream()
                                        .map(SnapshotRef::versionId)
                                        .distinct()
                                        .toList(),
                                refs.stream()
                                        .map(SnapshotRef::snapshotKey)
                                        .distinct()
                                        .toList())
                        .stream()
                        .map(row -> Map.entry(
                                new SnapshotRef(row.getVersionId(), row.getSnapshotKey()), row.getSnapshotId())));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<ElementRef, String> labels(long workspaceId, Collection<ElementRef> elements) {
        if (elements.isEmpty()) return Map.of();
        return only(
                elements,
                versions
                        .findAvailableLabels(
                                workspaceId,
                                elements.stream()
                                        .map(ElementRef::snapshotId)
                                        .distinct()
                                        .toList(),
                                elements.stream()
                                        .map(ElementRef::elementId)
                                        .distinct()
                                        .toList())
                        .stream()
                        .map(row -> Map.entry(new ElementRef(row.snapshotId(), row.elementId()), row.label())));
    }

    private static List<UUID> versionIds(Collection<Ref> refs) {
        return refs.stream().map(Ref::versionId).distinct().toList();
    }

    /** Keeps only the pairs the caller named, since the query selects on each part of the key separately. */
    private static <K, V> Map<K, V> only(Collection<K> refs, Stream<Map.Entry<K, V>> rows) {
        var wanted = Set.copyOf(refs);
        return rows.filter(row -> wanted.contains(row.getKey()))
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> submittedBy(long accountId) {
        return versions.findIdsSubmittedBy(accountId);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, Long> itemsOf(long workspaceId, Collection<UUID> versionIds) {
        if (versionIds.isEmpty()) return Map.of();
        return versions.findItems(workspaceId, Set.copyOf(versionIds)).stream()
                .collect(Collectors.toUnmodifiableMap(VersionItem::getVersionId, VersionItem::getItemId));
    }

    private Map<Ref, State> read(long workspaceId, Collection<Ref> refs) {
        if (refs.isEmpty()) return Map.of();
        var standing = new HashSet<>(versions.findStandingItemIds(
                workspaceId, refs.stream().map(Ref::teamItemId).distinct().toList()));
        var found = versions
                .findEnds(
                        workspaceId,
                        refs.stream().map(Ref::versionId).distinct().toList())
                .stream()
                .collect(Collectors.toMap(TeamItemVersionRepository.VersionEnd::getVersionId, Function.identity()));
        return refs.stream().distinct().collect(Collectors.toMap(Function.identity(), ref -> {
            if (!standing.contains(ref.teamItemId())) return State.ENDED;
            var version = found.get(ref.versionId());
            if (version == null || version.getItemId() != ref.teamItemId()) return State.UNKNOWN;
            return version.getEnded() ? State.ENDED : State.AVAILABLE;
        }));
    }
}
