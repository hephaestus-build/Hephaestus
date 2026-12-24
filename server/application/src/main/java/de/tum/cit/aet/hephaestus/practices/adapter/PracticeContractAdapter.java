package de.tum.cit.aet.hephaestus.practices.adapter;

import static java.util.stream.Collectors.toUnmodifiableMap;

import de.tum.cit.aet.hephaestus.practices.PracticeDrafts;
import de.tum.cit.aet.hephaestus.practices.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeVersions;
import de.tum.cit.aet.hephaestus.practices.contract.PresentPractice;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.model.PracticeState;
import de.tum.cit.aet.hephaestus.practices.model.PracticeVersion;
import de.tum.cit.aet.hephaestus.practices.review.feedbackmode.FeedbackModeResolver;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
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
    private final PracticeDrafts drafts;

    @Override
    public Map<Long, VersionFacts> versions(long workspaceId, Set<Long> versionIds) {
        if (versionIds.isEmpty()) return Map.of();
        return drafts.withDrafts(() -> versions.findWithPractices(workspaceId, versionIds).stream()
                .map(version -> facts(version.getPractice(), version))
                .collect(toUnmodifiableMap(VersionFacts::id, Function.identity())));
    }

    @Override
    public Map<Long, PresentPractice> practices(long workspaceId, Set<Long> practiceIds) {
        if (practiceIds.isEmpty()) return Map.of();
        return drafts.withDrafts(() -> practices.findByWorkspaceIdAndIdIn(workspaceId, practiceIds).stream()
                .map(PracticeContractAdapter::present)
                .collect(toUnmodifiableMap(PresentPractice::id, Function.identity())));
    }

    @Override
    public Map<Long, Instant> questionChangedAt(long workspaceId, Set<Long> versionIds) {
        if (versionIds.isEmpty()) return Map.of();
        return QuestionChanges.first(versionIds, versions.questionsOfOwners(workspaceId, versionIds));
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
                text(guidance, "whatGoodLooksLike"));
    }

    private static @Nullable String text(JsonNode owner, String field) {
        var value = owner.path(field);
        return value.isString() ? value.asString() : null;
    }
}
