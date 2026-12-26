package de.tum.cit.aet.hephaestus.practices.practice;

import static java.util.stream.Collectors.toUnmodifiableMap;

import de.tum.cit.aet.hephaestus.practices.contract.PracticeReviewKeys;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeVersions;
import de.tum.cit.aet.hephaestus.practices.contract.PresentPractice;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
import de.tum.cit.aet.hephaestus.practices.practice.feedbackmode.FeedbackModeResolver;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersion;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.QuestionChanges;
import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
class PracticeContractAdapter implements PracticeVersions {
    private final PracticeRepository practices;
    private final PracticeVersionRepository versions;
    private final PracticeGroupRepository groups;
    private final PracticeVersionService service;
    private final ReviewPracticeFilterRepository filters;

    @Override
    public Map<Long, VersionFacts> versions(long workspaceId, Set<Long> versionIds) {
        if (versionIds.isEmpty()) return Map.of();
        return inOrder(
                versions.findWithPracticesAndDrafts(workspaceId, versionIds),
                version -> facts(version.getPractice(), version),
                VersionFacts::id);
    }

    @Override
    public Map<Long, PresentPractice> practices(long workspaceId, Set<Long> practiceIds) {
        if (practiceIds.isEmpty()) return Map.of();
        return inOrder(
                practices.findWithDraftsByWorkspaceIdAndIdInOrderBySlugAsc(workspaceId, practiceIds),
                PracticeContractAdapter::present,
                PresentPractice::id);
    }

    @Override
    public Set<Long> matching(long workspaceId, @Nullable String practiceSlug, @Nullable String groupSlug) {
        if (practiceSlug == null && groupSlug == null) return Set.of();
        return Set.copyOf(filters.matchingPracticeIds(workspaceId, practiceSlug, groupSlug));
    }

    @Override
    public Map<Long, String> slugs(long workspaceId, Set<Long> practiceIds) {
        if (practiceIds.isEmpty()) return Map.of();
        return practices.assignmentLabelsWithDrafts(workspaceId, practiceIds).stream()
                .collect(toUnmodifiableMap(
                        PracticeRepository.AssignmentLabel::id, PracticeRepository.AssignmentLabel::slug));
    }

    @Override
    public boolean hasGroup(long workspaceId, String slug) {
        return groups.existsByWorkspaceIdAndSlug(workspaceId, slug);
    }

    @Override
    public Map<Long, Optional<String>> scannedKinds(long workspaceId, Set<Long> versionIds) {
        if (versionIds.isEmpty()) return Map.of();
        return versions.scanKinds(workspaceId, versionIds).stream()
                .collect(toUnmodifiableMap(
                        PracticeVersionRepository.ScanKind::getId, row -> Optional.ofNullable(row.getItemKind())));
    }

    @Override
    public Set<Long> withCurrentDigest(long workspaceId, Set<Long> versionIds) {
        if (versionIds.isEmpty()) return Set.of();
        return Set.copyOf(filters.versionsWithCurrentDigest(workspaceId, versionIds.toArray(Long[]::new)));
    }

    @Override
    public PracticeReviewKeys reviewKeys(long workspaceId, Set<Long> practiceIds) {
        if (practiceIds.isEmpty()) return new PracticeReviewKeys(Map.of());
        var rows = versions.findReviewDigests(workspaceId, practiceIds);
        var lowest = new HashMap<String, Long>();
        for (var row : rows) lowest.merge(digestOf(row), row.versionId(), Math::min);
        var keys = new HashMap<Long, Long>();
        for (var row : rows) keys.put(row.versionId(), lowest.getOrDefault(digestOf(row), row.versionId()));
        return new PracticeReviewKeys(keys);
    }

    // A version without a digest asks for a review of its own.
    private static String digestOf(PracticeVersionRepository.ReviewDigestRow row) {
        var digest = row.reviewDigest();
        return digest == null ? "version:" + row.versionId() : row.practiceId() + ":" + digest;
    }

    @Override
    public Map<Long, Instant> questionChangedAt(long workspaceId, Set<Long> versionIds) {
        if (versionIds.isEmpty()) return Map.of();
        return QuestionChanges.first(versionIds, versions.questionsOfOwners(workspaceId, versionIds));
    }

    @Override
    public Map<Long, Set<Long>> sameQuestion(long workspaceId, Set<Long> versionIds) {
        return service.sameQuestion(workspaceId, versionIds);
    }

    /** Only the database knows the order of its collation, so the answer keeps the order of the rows. */
    private static <R, V> Map<Long, V> inOrder(List<R> rows, Function<R, V> toValue, Function<V, Long> id) {
        Map<Long, V> values = new LinkedHashMap<>();
        for (R row : rows) {
            V value = toValue.apply(row);
            values.put(id.apply(value), value);
        }
        return Collections.unmodifiableMap(values);
    }

    private static PresentPractice present(Practice practice) {
        var group = practice.getGroup();
        var chosen = FeedbackModeResolver.chosenMode(practice);
        return new PresentPractice(
                practice.getId(),
                practice.getSlug(),
                practice.getPosition(),
                group == null ? null : new PresentPractice.Group(group.getSlug(), group.getName(), group.getPosition()),
                practice.getState() != PracticeState.DRAFT,
                practice.getState().name(),
                chosen == null ? null : chosen.name(),
                facts(practice, practice.getCurrentVersion()));
    }

    private static VersionFacts facts(Practice practice, PracticeVersion version) {
        var definition = version.getDefinition();
        var guidance = definition.path("guidance");
        return new VersionFacts(
                Objects.requireNonNull(version.getId()),
                practice.getId(),
                practice.getSlug(),
                version.getNumber(),
                version.getName(),
                version.getReviewDigest(),
                text(definition, "about"),
                text(guidance, "whyItMatters"),
                text(guidance, "whatGoodLooksLike"),
                questions(definition));
    }

    private static Map<String, String> questions(JsonNode definition) {
        Map<String, String> texts = new HashMap<>();
        for (var question : definition.path("questions")) {
            var key = text(question, "key");
            var words = text(question, "text");
            if (key != null && words != null) texts.putIfAbsent(key, words);
        }
        return texts;
    }

    private static @Nullable String text(JsonNode owner, String field) {
        var value = owner.path(field);
        return value.isString() ? value.asString() : null;
    }
}
