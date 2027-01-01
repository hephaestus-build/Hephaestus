package de.tum.cit.aet.hephaestus.mentoring.feedback.page;

import de.tum.cit.aet.hephaestus.mentoring.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackBasisRepository;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackDisplayEvidence;
import de.tum.cit.aet.hephaestus.mentoring.feedback.TextSource;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPractices;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.contract.PresentPractice;
import de.tum.cit.aet.hephaestus.practices.contract.VersionAt;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.check.FeedbackViews;
import de.tum.cit.aet.hephaestus.reviews.check.FeedbackViews.OpportunityRequest;
import de.tum.cit.aet.hephaestus.reviews.check.PageChecks;
import de.tum.cit.aet.hephaestus.reviews.check.CheckFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.check.CheckVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.check.trend.WorkResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.time.Instant;
import java.util.ArrayList;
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

    private final FeedbackBasisRepository basis;
    private final CheckFactsQuery checks;
    private final PageChecks pageChecks;
    private final Practices practices;
    private final FeedbackPractices feedbackPractices;
    private final CheckVisibilityPolicy visibility;
    private final FeedbackViews views;

    /** The feedback mode of a practice that sets none of its own. */
    public FeedbackMode workspaceFeedbackMode(long workspaceId) {
        return feedbackPractices.workspaceFeedbackMode(workspaceId);
    }

    public Map<UUID, List<CheckFacts>> visibleEvidence(long workspaceId, Collection<UUID> feedbackIds) {
        return evidence(workspaceId, feedbackIds, Map.of());
    }

    public Map<UUID, List<CheckFacts>> cardEvidence(long workspaceId, List<Feedback> cards) {
        var byId = cards.stream().collect(Collectors.toMap(Feedback::getId, card -> card));
        return evidence(workspaceId, byId.keySet(), byId);
    }

    private Map<UUID, List<CheckFacts>> evidence(
            long workspaceId, Collection<UUID> feedbackIds, Map<UUID, Feedback> cardViews) {
        if (feedbackIds.isEmpty()) {
            return Map.of();
        }
        List<TextSource> edges = basis.findByWorkspaceIdAndFeedbackIdInOrderByOrdinalAsc(workspaceId, feedbackIds);
        var rows = checks.facts(
                workspaceId,
                edges.stream().map(TextSource::getCheckId).distinct().toList());
        var permitted = visibility.permitsShown(workspaceId, rows, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        Map<UUID, CheckFacts> byId = rows.stream().collect(Collectors.toMap(CheckFacts::id, Function.identity()));
        Map<UUID, List<TextSource>> byFeedback =
                edges.stream().collect(Collectors.groupingBy(TextSource::getFeedbackId));
        Map<UUID, List<CheckFacts>> visible = new LinkedHashMap<>();
        byFeedback.forEach((feedbackId, support) -> {
            // Permission still covers the full basis when the card shows only some of its evidence.
            if (support.stream().allMatch(edge -> permitted.contains(edge.getCheckId()))) {
                var card = cardViews.get(feedbackId);
                var shown = support.stream()
                        .filter(edge -> card == null || !FeedbackDisplayEvidence.excludes(card, edge.getOrdinal()))
                        .map(edge -> Objects.requireNonNull(byId.get(edge.getCheckId())))
                        .distinct()
                        .sorted(Comparator.comparing(CheckFacts::recordedAt).reversed())
                        .toList();
                if (!shown.isEmpty()) visible.put(feedbackId, shown);
            }
        });
        return visible;
    }

    public Map<UUID, Long> visiblePracticeIds(long workspaceId, Collection<UUID> feedbackIds) {
        return visibleEvidence(workspaceId, feedbackIds).entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(
                        Map.Entry::getKey, entry -> entry.getValue().getFirst().practiceId()));
    }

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
            Collection<Feedback> feedback,
            Map<UUID, List<CheckFacts>> evidence,
            Map<UUID, Instant> practiceChangedAt,
            Instant now) {
        var withEvidence = feedback.stream()
                .filter(piece -> evidence.containsKey(piece.getId()))
                .toList();
        var oldest = withEvidence.stream().map(Feedback::getCreatedAt).min(Comparator.naturalOrder());
        if (oldest.isEmpty()) {
            return Map.of();
        }
        var developers = withEvidence.stream().map(Feedback::getDeveloperId).collect(Collectors.toSet());
        var practiceIds = withEvidence.stream()
                .map(piece -> Objects.requireNonNull(evidence.get(piece.getId())))
                .filter(support -> !support.isEmpty())
                .map(support -> support.getFirst().practiceId())
                .collect(Collectors.toSet());
        var later = pageChecks.later(workspaceId, developers, practiceIds, oldest.get(), now);
        var allowed = visibility.permitsAll(workspaceId, later, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        List<OpportunityRequest> requests = new ArrayList<>();
        for (Feedback piece : withEvidence) {
            List<CheckFacts> support = evidence.get(piece.getId());
            if (support == null || support.isEmpty() || practiceChangedAt.containsKey(piece.getId())) {
                continue;
            }
            requests.add(new OpportunityRequest(
                    piece.getId(), support.getFirst().practiceId(), piece.getDeveloperId(), piece.getCreatedAt()));
        }
        // The check above already required current sources; the resolution reads no freshness of its own.
        return views.opportunities(
                workspaceId,
                later.stream().filter(row -> allowed.contains(row.id())).toList(),
                requests);
    }

    public Map<UUID, Instant> resolvedByWorkAt(long workspaceId, Collection<Feedback> feedback, Instant now) {
        var evidence = visibleEvidence(
                workspaceId, feedback.stream().map(Feedback::getId).toList());
        Map<UUID, Instant> resolved = new LinkedHashMap<>();
        workResolutions(workspaceId, feedback, evidence, practiceChangedAt(evidence), now)
                .forEach((id, resolution) -> {
                    Instant at = resolution.resolvedAt();
                    if (at != null) {
                        resolved.put(id, at);
                    }
                });
        return resolved;
    }
}
