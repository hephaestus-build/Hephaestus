package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.learning.contract.Practices;
import de.tum.cit.aet.hephaestus.learning.contract.PresentPractice;
import de.tum.cit.aet.hephaestus.learning.contract.VersionAt;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.DeliveredFeedback;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.PageChecks;
import de.tum.cit.aet.hephaestus.reviews.checks.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.FeedbackViews;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.FeedbackViews.OpportunityRequest;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.trend.WorkResolution;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnServerRole
public class PracticePageFeedbackBasis {

    private final PageChecks pageChecks;
    private final Practices practices;
    private final CheckVisibilityPolicy visibility;
    private final FeedbackViews views;

    /** The practices of these checks that are in use, as they are now. */
    public Map<Long, PresentPractice> practices(long workspaceId, Collection<CheckFacts> checks) {
        return practicesById(
                workspaceId, checks.stream().map(CheckFacts::practiceId).collect(Collectors.toSet()));
    }

    /** The practices with these IDs that are in use, as they are now. */
    public Map<Long, PresentPractice> practicesById(long workspaceId, Set<Long> practiceIds) {
        return practices.practices(workspaceId, practiceIds).values().stream()
                .filter(PresentPractice::inUse)
                .collect(Collectors.toMap(PresentPractice::id, Function.identity()));
    }

    public Map<UUID, Instant> practiceChangedAt(Map<UUID, List<CheckFacts>> evidenceByFeedback) {
        Map<Long, Map<VersionAt, Instant>> changedAt = new HashMap<>();
        evidenceByFeedback.values().stream()
                .flatMap(List::stream)
                .filter(check -> check.practiceVersionId() != null)
                .collect(Collectors.groupingBy(
                        CheckFacts::workspaceId,
                        Collectors.mapping(PracticePageFeedbackBasis::versionAt, Collectors.toSet())))
                .forEach((workspaceId, versions) ->
                        changedAt.put(workspaceId, practices.questionChangedAt(workspaceId, versions)));
        Map<UUID, Instant> changed = new LinkedHashMap<>();
        evidenceByFeedback.forEach((feedbackId, evidence) -> evidence.stream()
                .filter(check -> check.practiceVersionId() != null)
                .map(check -> Objects.requireNonNull(changedAt.get(check.workspaceId()))
                        .get(versionAt(check)))
                .filter(Objects::nonNull)
                .min(Comparator.naturalOrder())
                .ifPresent(first -> changed.put(feedbackId, first)));
        return changed;
    }

    private static VersionAt versionAt(CheckFacts check) {
        return new VersionAt(Objects.requireNonNull(check.practiceVersionId()), check.recordedAt());
    }

    public static @Nullable Instant resolvedByDeveloperAt(@Nullable FeedbackResponseDTO response) {
        if (response == null) {
            return null;
        }
        return response.resolution() == FeedbackResolution.ADDRESSED
                        || response.resolution() == FeedbackResolution.NOT_APPLICABLE
                ? response.createdAt()
                : null;
    }

    /**
     * When the developer disagreed, if that answer stands. It is apart from {@link #resolvedByDeveloperAt}, which also
     * decides what a later review may send.
     */
    static @Nullable Instant disagreedAt(@Nullable FeedbackResponseDTO response) {
        return response != null && response.resolution() == FeedbackResolution.DISAGREE ? response.createdAt() : null;
    }

    public Map<UUID, WorkResolution> workResolutions(
            long workspaceId,
            Collection<DeliveredFeedback.Card> cards,
            Map<UUID, Instant> practiceChangedAt,
            Instant now) {
        var oldest = cards.stream().map(DeliveredFeedback.Card::at).min(Comparator.naturalOrder());
        if (oldest.isEmpty()) return Map.of();
        var developers = cards.stream()
                .map(card -> Objects.requireNonNull(card.check().about().accountId()))
                .collect(Collectors.toSet());
        var practiceIds = cards.stream().map(card -> card.check().practiceId()).collect(Collectors.toSet());
        var later = pageChecks.later(workspaceId, developers, practiceIds, oldest.get(), now);
        var allowed = visibility.permitsAll(workspaceId, later, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        var requests = cards.stream()
                .filter(card -> !practiceChangedAt.containsKey(card.id()))
                .map(card -> new OpportunityRequest(
                        card.id(),
                        card.check().practiceId(),
                        Objects.requireNonNull(card.check().about().accountId()),
                        card.at()))
                .toList();
        return views.opportunities(
                workspaceId,
                later.stream().filter(row -> allowed.contains(row.id())).toList(),
                requests);
    }
}
