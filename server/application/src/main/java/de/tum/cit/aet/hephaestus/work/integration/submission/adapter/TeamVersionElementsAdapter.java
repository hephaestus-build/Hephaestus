package de.tum.cit.aet.hephaestus.work.integration.submission.adapter;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamVersionElements;
import de.tum.cit.aet.hephaestus.work.integration.submission.TeamItemVersionRepository;
import de.tum.cit.aet.hephaestus.work.integration.submission.TeamSnapshotRole;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamVersionElementsAdapter implements TeamVersionElements {
    private final TeamItemVersionRepository versions;
    private final TeamItemSource source;

    @Override
    public Set<ItemKind> kinds() {
        return source.kinds();
    }

    @Override
    public boolean supports(ItemRef item) {
        return source.supports(item);
    }

    @Override
    public List<ElementSpan> elements(long workspaceId, long itemId, ItemKind kind, UUID versionId) {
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

    @Override
    public Optional<SnapshotRef> snapshot(String cited, String path) {
        String prefix;
        TeamSnapshotRole role;
        if (cited.equals(TeamItemSource.ELEMENTS.value())) {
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
