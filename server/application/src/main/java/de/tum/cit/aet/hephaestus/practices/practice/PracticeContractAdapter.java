package de.tum.cit.aet.hephaestus.practices.practice;

import static java.util.stream.Collectors.toUnmodifiableMap;

import de.tum.cit.aet.hephaestus.practices.contract.BundleMatch;
import de.tum.cit.aet.hephaestus.practices.contract.CatalogPractice;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackContext;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.MeaningKeys;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeFeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeVersions;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.contract.PresentPractice;
import de.tum.cit.aet.hephaestus.practices.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.practices.contract.VersionAt;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
import de.tum.cit.aet.hephaestus.practices.practice.feedbackmode.FeedbackModeResolver;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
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
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
class PracticeContractAdapter implements Practices, PracticeVersions {
    private final PracticeRepository practices;
    private final PracticeVersionRepository versions;
    private final PracticeGroupRepository groups;
    private final PracticeVersionService service;
    private final ReviewPracticeFilterRepository filters;
    private final JsonMapper mapper;
    private final ObjectProvider<PracticeReadService> serverReads;

    @Override
    public Map<Long, VersionFacts> versions(long workspaceId, Set<Long> versionIds) {
        if (versionIds.isEmpty()) return Map.of();
        return inOrder(
                practices.versionsWithDraftsAndCurrentMeaning(workspaceId, versionIds),
                row -> facts(row.practice(), row.version(), row.currentMeaningKey()),
                VersionFacts::id);
    }

    @Override
    public Map<Long, PresentPractice> practices(long workspaceId, Set<Long> practiceIds) {
        if (practiceIds.isEmpty()) return Map.of();
        return inOrder(
                practices.findWithDraftsByWorkspaceIdAndIdInOrderBySlugAsc(workspaceId, practiceIds),
                this::present,
                PresentPractice::id);
    }

    @Override
    public Map<Long, String> slugs(long workspaceId, Set<Long> practiceIds) {
        if (practiceIds.isEmpty()) return Map.of();
        return practices.assignmentLabelsWithDrafts(workspaceId, practiceIds).stream()
                .collect(toUnmodifiableMap(
                        PracticeRepository.AssignmentLabel::id, PracticeRepository.AssignmentLabel::slug));
    }

    @Override
    public Set<Long> bySlug(long workspaceId, @Nullable String practiceSlug, @Nullable String groupSlug) {
        if (practiceSlug == null && groupSlug == null) return Set.of();
        return Set.copyOf(filters.matchingPracticeIds(workspaceId, practiceSlug, groupSlug));
    }

    @Override
    public List<PresentPractice> inUse(long workspaceId) {
        return practices.findInUseBySlug(workspaceId).stream()
                .map(this::present)
                .toList();
    }

    @Override
    public List<PresentPractice.Group> groups(long workspaceId) {
        return groups.findByWorkspaceIdOrderByPositionAscNameAsc(workspaceId).stream()
                .map(PracticeContractAdapter::group)
                .toList();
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
    public MeaningKeys meanings(long workspaceId, Set<Long> practiceIds) {
        if (practiceIds.isEmpty()) return new MeaningKeys(Map.of());
        return new MeaningKeys(versions.findMeanings(workspaceId, practiceIds).stream()
                .collect(toUnmodifiableMap(
                        PracticeVersionRepository.VersionMeaning::versionId,
                        PracticeVersionRepository.VersionMeaning::meaningKey)));
    }

    @Override
    public Map<VersionAt, Instant> questionChangedAt(long workspaceId, Set<VersionAt> asked) {
        if (asked.isEmpty()) return Map.of();
        var versionIds = asked.stream().map(VersionAt::versionId).collect(Collectors.toSet());
        return QuestionChanges.first(asked, versions.questionsOfOwners(workspaceId, versionIds));
    }

    @Override
    public FeedbackMode workspaceFeedbackMode(long workspaceId) {
        return serverReads.getObject().workspaceFeedbackMode(workspaceId);
    }

    @Override
    public List<CatalogPractice> list(long workspaceId) {
        return serverReads.getObject().list(workspaceId);
    }

    @Override
    public Map<Long, FeedbackContext> feedbackContext(long workspaceId, Set<Long> versionIds) {
        return serverReads.getObject().feedbackContext(workspaceId, versionIds);
    }

    @Override
    public BundleMatch bundleMatches(long workspaceId, Set<Long> practiceIds, Set<Long> versionIds) {
        return serverReads.getObject().bundleMatches(workspaceId, practiceIds, versionIds);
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

    private PresentPractice present(Practice practice) {
        var group = practice.getGroup();
        var chosen = FeedbackModeResolver.chosenMode(practice);
        var current = practice.getCurrentVersion();
        return new PresentPractice(
                practice.getId(),
                practice.getSlug(),
                practice.getPosition(),
                group == null ? null : group(group),
                practice.getState() != PracticeState.DRAFT,
                practice.getState().name(),
                practice.getKind().value(),
                practice.isStopped(),
                chosen == null ? new PracticeFeedbackMode.FollowsWorkspace() : new PracticeFeedbackMode.Own(chosen),
                practice.getStoppedAt(),
                facts(practice, current, current.getMeaningKey()));
    }

    private static PresentPractice.Group group(PracticeGroup group) {
        return new PresentPractice.Group(
                group.getSlug(),
                group.getName(),
                group.getPosition(),
                group.getDescription(),
                group.getIcon(),
                group.getColor(),
                group.isShownToPeople());
    }

    private VersionFacts facts(Practice practice, PracticeVersion version, @Nullable Long currentMeaningKey) {
        var definition = version.getDefinition();
        var readable = PracticeDefinition.readable(mapper, definition) != null;
        var guidance = definition.path("guidance");
        return new VersionFacts(
                Objects.requireNonNull(version.getId()),
                practice.getId(),
                practice.getSlug(),
                version.getNumber(),
                version.getName(),
                version.getMeaningKey(),
                currentMeaningKey,
                ReviewedByKind.HEPHAESTUS.name().equals(text(definition.path("reviewedBy"), "by")),
                readable,
                text(definition.path("scan"), "itemKind"),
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
