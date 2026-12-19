package de.tum.cit.aet.hephaestus.work.integration.submission.adapter;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedElements;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.work.integration.submission.TeamItemVersionRepository;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SubmittedElementsAdapter implements SubmittedElements {
    private final TeamItemVersionRepository versions;

    @Override
    @Transactional(readOnly = true)
    public Map<String, Element> elements(
            long workspaceId, SubmittedVersions.Ref version, Collection<String> elementIds) {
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
}
