package de.tum.cit.aet.hephaestus.learning.practice;

import de.tum.cit.aet.hephaestus.learning.contract.CatalogPractice;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackContext;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackPractices;
import de.tum.cit.aet.hephaestus.learning.material.PracticeGuidanceRules;
import de.tum.cit.aet.hephaestus.learning.practice.feedbackmode.FeedbackModeResolver;
import de.tum.cit.aet.hephaestus.learning.spi.WorkspaceReviewDefaultsProvider;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersion;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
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

/** Workspace reads for Hephaestus. A missing or foreign ID has no answer. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
class PracticeReadService implements FeedbackPractices {
    private final PracticeRepository practices;
    private final PracticeVersionRepository versions;
    private final PracticeVersionService definitions;
    private final WorkspaceReviewDefaultsProvider defaults;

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
                definition.path("commentAtPlace").asBoolean(false),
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
}
