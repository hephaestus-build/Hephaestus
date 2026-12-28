package de.tum.cit.aet.hephaestus.practices.practice;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.catalog.BundledStandards;
import de.tum.cit.aet.hephaestus.practices.catalog.ResearchPracticeRepository;
import de.tum.cit.aet.hephaestus.practices.contract.BundleMatch;
import de.tum.cit.aet.hephaestus.practices.contract.CatalogPractice;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackContext;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeVersions;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.contract.PresentPractice;
import de.tum.cit.aet.hephaestus.practices.contract.VersionAt;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
import de.tum.cit.aet.hephaestus.practices.practice.feedbackmode.FeedbackModeResolver;
import de.tum.cit.aet.hephaestus.practices.spi.WorkspaceReviewDefaultsProvider;
import de.tum.cit.aet.hephaestus.practices.version.PracticeGuidanceRules;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersion;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.QuestionChanges;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** Workspace reads for the Mentor and research. A missing or foreign ID has no answer. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
class PracticeReadService implements Practices {
    private final PracticeVersions reads;
    private final PracticeRepository practices;
    private final PracticeVersionRepository versions;
    private final PracticeVersionService definitions;
    private final WorkspaceReviewDefaultsProvider defaults;
    private final ResearchPracticeRepository research;
    private final BundledStandards bundled;

    @Override
    public Map<Long, PresentPractice> facts(long workspaceId, Set<Long> practiceIds) {
        return reads.practices(workspaceId, practiceIds);
    }

    @Override
    public Map<Long, VersionFacts> versions(long workspaceId, Set<Long> versionIds) {
        return reads.versions(workspaceId, versionIds);
    }

    @Override
    public Set<Long> bySlug(long workspaceId, @Nullable String practiceSlug, @Nullable String groupSlug) {
        return reads.matching(workspaceId, practiceSlug, groupSlug);
    }

    @Override
    public Map<VersionAt, Instant> questionChangedAt(long workspaceId, Set<VersionAt> asked) {
        if (asked.isEmpty()) return Map.of();
        var versionIds = asked.stream().map(VersionAt::versionId).collect(Collectors.toSet());
        return QuestionChanges.first(asked, versions.questionsOfOwners(workspaceId, versionIds));
    }

    @Override
    public FeedbackMode workspaceFeedbackMode(long workspaceId) {
        return defaults.forWorkspace(workspaceId).defaultFeedbackMode();
    }

    /** Practices visible in a conversation, in catalog order. */
    @Override
    public List<CatalogPractice> list(long workspaceId) {
        var mode = defaults.rawDefaultFeedbackMode(workspaceId);
        return practices.findAllForCatalog(workspaceId).stream()
                .filter(practice ->
                        practice.getGroup() == null || practice.getGroup().isShownToPeople())
                .filter(practice -> FeedbackModeResolver.effectiveModeOf(practice, mode) != FeedbackMode.OFF)
                .map(practice -> {
                    var definition = definitions.definitionOf(practice.getCurrentVersion());
                    var guidance = definition.guidance();
                    return new CatalogPractice(
                            practice.getSlug(),
                            definition.name(),
                            definition.criteria(),
                            guidance.whyItMatters(),
                            guidance.whatGoodLooksLike(),
                            guidance.visual() == null ? null : guidance.visual().alt(),
                            guidance.guide() == null
                                    ? null
                                    : PracticeGuidanceRules.describeFigures(
                                            guidance.guide().markdown()));
                })
                .toList();
    }

    @Override
    public Map<Long, FeedbackContext> feedbackContext(long workspaceId, Set<Long> versionIds) {
        if (versionIds.isEmpty()) return Map.of();
        return versions.findWithPracticesAndDrafts(workspaceId, versionIds).stream()
                .collect(Collectors.toUnmodifiableMap(
                        v -> Objects.requireNonNull(v.getId()), PracticeReadService::context));
    }

    private static FeedbackContext context(PracticeVersion version) {
        var definition = version.getDefinition();
        var guidance = definition.path("guidance");
        var limits = definition
                .path("reviewedBy")
                .path("limits")
                .valueStream()
                .map(limit -> limit.path("description"))
                .filter(JsonNode::isString)
                .map(JsonNode::asString)
                .toList();
        return new FeedbackContext(
                version.getName(),
                guidance.path("whyItMatters").asString(null),
                guidance.path("whatGoodLooksLike").asString(null),
                limits,
                definition.path("lineNotes").asBoolean(false),
                version.getMeaningKey(),
                requiredState(definition.path("reviewOn").path("state")));
    }

    /** A missing condition or a malformed list must still refuse delivery. An empty object permits any state. */
    private static @Nullable Map<String, List<String>> requiredState(JsonNode state) {
        if (!state.isObject()) return null;
        Map<String, List<String>> required = new HashMap<>();
        for (String key : state.propertyNames()) {
            var allowed = state.path(key);
            if (!allowed.isArray()) return null;
            required.put(
                    key,
                    allowed.valueStream()
                            .filter(JsonNode::isString)
                            .map(JsonNode::asString)
                            .toList());
        }
        return Map.copyOf(required);
    }

    @Override
    public BundleMatch bundleMatches(long workspaceId, Set<Long> practiceIds, Set<Long> versionIds) {
        var origins = research.practices(workspaceId, practiceIds.toArray(Long[]::new)).stream()
                .map(row -> new BundleMatch.ResearchPractice(row.getId(), row.getCatalogSlug()))
                .toList();
        var recorded = research.versions(workspaceId, versionIds.toArray(Long[]::new)).stream()
                .map(row -> new BundleMatch.ResearchVersion(
                        row.getId(),
                        row.getPracticeId(),
                        row.getReviewDigest(),
                        row.getPracticeKey() == null
                                ? null
                                : new BundleMatch.Workflow(
                                        row.getPracticeKey(), Objects.requireNonNull(row.getWorkflowDigest()))))
                .toList();
        return new BundleMatch(origins, recorded, bundled.bySlug());
    }
}
