package de.tum.cit.aet.hephaestus.learning.practice;

import static java.util.stream.Collectors.toUnmodifiableMap;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersion;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
class ReviewPracticeQueriesAdapter implements ReviewPracticeQueries {
    private final PracticeRepository practices;
    private final PracticeVersionRepository versions;
    private final PracticeGroupRepository groups;
    private final IntegrationManifestRegistry manifests;

    @Override
    public List<PracticeFacts> inUse(long workspaceId) {
        return inUse(practices.findByWorkspaceId(workspaceId)).toList();
    }

    @Override
    public List<PracticeFacts> inUseForKind(long workspaceId, ItemKind kind) {
        return inUse(practices.findByWorkspaceIdAndKind(workspaceId, new PracticeKind(manifests.common(kind))))
                .toList();
    }

    @Override
    public Map<Long, PracticeFacts> inUseById(long workspaceId, Set<Long> practiceIds) {
        if (practiceIds.isEmpty()) return Map.of();
        return inUse(practices.findByWorkspaceIdAndIdIn(workspaceId, practiceIds))
                .collect(toUnmodifiableMap(PracticeFacts::id, Function.identity()));
    }

    @Override
    public Map<String, Long> idsInUse(long workspaceId, Set<String> slugs) {
        if (slugs.isEmpty()) return Map.of();
        return practices.idsBySlug(workspaceId, slugs).stream()
                .collect(toUnmodifiableMap(PracticeRepository.SlugId::slug, PracticeRepository.SlugId::id));
    }

    @Override
    public Optional<PracticeFacts> forTrial(long workspaceId, long practiceId) {
        return practices
                .findWithDraftsByIdAndWorkspaceId(practiceId, workspaceId)
                .map(ReviewPracticeQueriesAdapter::practice);
    }

    @Override
    public Map<Long, PracticeVersionFacts> versions(long workspaceId, Set<Long> versionIds) {
        if (versionIds.isEmpty()) return Map.of();
        return versions.findWithPracticesAndDrafts(workspaceId, versionIds).stream()
                .map(PracticeVersion::reviewFacts)
                .collect(toUnmodifiableMap(PracticeVersionFacts::id, Function.identity()));
    }

    @Override
    public Map<Long, Long> meaningKeysAt(long workspaceId, Set<Long> practiceIds, Instant at) {
        if (practiceIds.isEmpty()) return Map.of();
        return versions.findAt(workspaceId, practiceIds, at).stream()
                .collect(toUnmodifiableMap(
                        PracticeVersionRepository.MeaningAt::practiceId,
                        PracticeVersionRepository.MeaningAt::meaningKey));
    }

    @Override
    public List<PracticeGroupFacts> shownGroups(long workspaceId) {
        return groups.findByWorkspaceIdAndShownToPeopleTrueOrderByPositionAscNameAsc(workspaceId).stream()
                .map(ReviewPracticeQueriesAdapter::group)
                .toList();
    }

    private static Stream<PracticeFacts> inUse(List<Practice> rows) {
        return rows.stream()
                .filter(p -> p.getState() != PracticeState.DRAFT)
                .map(ReviewPracticeQueriesAdapter::practice);
    }

    private static PracticeFacts practice(Practice row) {
        var group = row.getGroup();
        var current = row.getCurrentVersion().reviewFacts();
        return new PracticeFacts(
                current.workspaceId(),
                row.getId(),
                row.getSlug(),
                row.getKind(),
                row.getPosition(),
                group == null ? null : group(group),
                current,
                row.isStopped(),
                row.getStoppedAt());
    }

    private static PracticeGroupFacts group(PracticeGroup row) {
        return new PracticeGroupFacts(
                row.getSlug(), row.getName(), row.getDescription(), row.getIcon(), row.getColor());
    }
}
