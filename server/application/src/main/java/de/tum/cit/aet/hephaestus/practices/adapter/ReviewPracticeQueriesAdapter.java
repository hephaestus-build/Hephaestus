package de.tum.cit.aet.hephaestus.practices.adapter;

import static java.util.stream.Collectors.toUnmodifiableMap;

import de.tum.cit.aet.hephaestus.practices.PracticeDrafts;
import de.tum.cit.aet.hephaestus.practices.PracticeGroupRepository;
import de.tum.cit.aet.hephaestus.practices.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.model.PracticeGroup;
import de.tum.cit.aet.hephaestus.practices.model.PracticeState;
import de.tum.cit.aet.hephaestus.practices.model.PracticeVersion;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeAssignments;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeGroups;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
class ReviewPracticeQueriesAdapter implements ReviewPracticeQueries, ReviewPracticeAssignments, ReviewPracticeGroups {
    private final PracticeRepository practices;
    private final PracticeVersionRepository versions;
    private final PracticeGroupRepository groups;
    private final PracticeDrafts drafts;
    private final ReviewPracticeFilterRepository filters;

    @Override
    public Set<Long> matchingPracticeIds(long workspaceId, @Nullable String practiceSlug, @Nullable String groupSlug) {
        if (practiceSlug == null && groupSlug == null) return Set.of();
        return Set.copyOf(filters.matchingPracticeIds(workspaceId, practiceSlug, groupSlug));
    }

    @Override
    public Set<Long> versionsWithCurrentDigest(long workspaceId, Set<Long> versionIds) {
        if (versionIds.isEmpty()) return Set.of();
        return Set.copyOf(filters.versionsWithCurrentDigest(workspaceId, versionIds.toArray(Long[]::new)));
    }

    @Override
    public Map<Long, AssignedPractice> assignedPractices(long workspaceId, Set<Long> practiceIds) {
        if (practiceIds.isEmpty()) return Map.of();
        return drafts.withDrafts(() -> practices.assignmentLabels(workspaceId, practiceIds).stream()
                .collect(toUnmodifiableMap(
                        PracticeRepository.AssignmentLabel::id,
                        row -> new AssignedPractice(row.slug(), row.editedIn()))));
    }

    @Override
    public Map<Long, ScanScope> scanScopes(long workspaceId, Set<Long> versionIds) {
        if (versionIds.isEmpty()) return Map.of();
        return versions.scanKinds(workspaceId, versionIds).stream()
                .collect(toUnmodifiableMap(
                        PracticeVersionRepository.ScanKind::getId, row -> new ScanScope(row.getItemKind())));
    }

    @Override
    public List<PracticeFacts> inUse(long workspaceId) {
        return inUse(practices.findByWorkspaceId(workspaceId)).toList();
    }

    @Override
    public List<PracticeFacts> inUseForKind(long workspaceId, ItemKind kind) {
        return inUse(practices.findByWorkspaceIdAndKind(workspaceId, kind)).toList();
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
        return drafts.withDrafts(() ->
                practices.findByIdAndWorkspaceId(practiceId, workspaceId).map(ReviewPracticeQueriesAdapter::practice));
    }

    @Override
    public Map<Long, PracticeVersionFacts> versions(long workspaceId, Set<Long> versionIds) {
        if (versionIds.isEmpty()) return Map.of();
        return drafts.withDrafts(() -> versions.findWithPractices(workspaceId, versionIds).stream()
                .map(PracticeVersion::reviewFacts)
                .collect(toUnmodifiableMap(PracticeVersionFacts::id, Function.identity())));
    }

    @Override
    public Map<Long, String> reviewDigestsAt(long workspaceId, Set<Long> practiceIds, Instant at) {
        if (practiceIds.isEmpty()) return Map.of();
        return versions.findAt(workspaceId, practiceIds, at).stream()
                .collect(toUnmodifiableMap(
                        PracticeVersionRepository.DigestAt::practiceId,
                        PracticeVersionRepository.DigestAt::reviewDigest));
    }

    @Override
    public List<PracticeGroupFacts> shownGroups(long workspaceId) {
        return groups.findByWorkspaceIdAndShownToPeopleTrueOrderByPositionAscNameAsc(workspaceId).stream()
                .map(ReviewPracticeQueriesAdapter::group)
                .toList();
    }

    @Override
    public boolean groupExists(long workspaceId, String slug) {
        return groups.existsByWorkspaceIdAndSlug(workspaceId, slug);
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
