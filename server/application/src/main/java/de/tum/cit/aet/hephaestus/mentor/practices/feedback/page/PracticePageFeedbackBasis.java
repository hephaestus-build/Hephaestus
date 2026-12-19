package de.tum.cit.aet.hephaestus.mentor.practices.feedback.page;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.FeedbackBasis;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.FeedbackBasisRepository;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.FeedbackDisplayEvidence;
import de.tum.cit.aet.hephaestus.practices.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.model.PracticeVersion;
import de.tum.cit.aet.hephaestus.reviews.practices.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.model.Result;
import de.tum.cit.aet.hephaestus.reviews.practices.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.practices.result.ResultFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.practices.result.ResultViewQuery;
import de.tum.cit.aet.hephaestus.reviews.practices.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.practices.result.trend.WorkResolution;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.workspaces.practices.review.WorkspaceReviewDefaultsProvider;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
    private final ResultFactsQuery results;
    private final PracticeRepository practices;
    private final PracticeVersionRepository versions;
    private final ResultVisibilityPolicy visibility;
    private final ResultViewQuery views;
    private final WorkspaceReviewDefaultsProvider defaults;

    /** The feedback mode of a practice that sets none of its own. */
    public FeedbackMode workspaceFeedbackMode(long workspaceId) {
        return defaults.forWorkspace(workspaceId).defaultFeedbackMode();
    }

    public Map<UUID, List<ResultFacts>> visibleEvidence(long workspaceId, Collection<UUID> feedbackIds) {
        return evidence(workspaceId, feedbackIds, Map.of());
    }

    public Map<UUID, List<ResultFacts>> cardEvidence(long workspaceId, List<Feedback> cards) {
        var byId = cards.stream().collect(Collectors.toMap(Feedback::getId, card -> card));
        return evidence(workspaceId, byId.keySet(), byId);
    }

    private Map<UUID, List<ResultFacts>> evidence(
            long workspaceId, Collection<UUID> feedbackIds, Map<UUID, Feedback> cardViews) {
        if (feedbackIds.isEmpty()) {
            return Map.of();
        }
        List<FeedbackBasis> edges = basis.findByWorkspaceIdAndFeedbackIdInOrderByOrdinalAsc(workspaceId, feedbackIds);
        var rows = results.facts(
                workspaceId,
                edges.stream().map(FeedbackBasis::getResultId).distinct().toList());
        var permitted = visibility.permitsShown(workspaceId, rows, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        Map<UUID, ResultFacts> byId = rows.stream().collect(Collectors.toMap(ResultFacts::id, Function.identity()));
        Map<UUID, List<FeedbackBasis>> byFeedback =
                edges.stream().collect(Collectors.groupingBy(FeedbackBasis::getFeedbackId));
        Map<UUID, List<ResultFacts>> visible = new LinkedHashMap<>();
        byFeedback.forEach((feedbackId, support) -> {
            // Permission still covers the full basis when the card shows only some of its evidence.
            if (support.stream().allMatch(edge -> permitted.contains(edge.getResultId()))) {
                var card = cardViews.get(feedbackId);
                var shown = support.stream()
                        .filter(edge -> card == null || !FeedbackDisplayEvidence.excludes(card, edge.getOrdinal()))
                        .map(edge -> Objects.requireNonNull(byId.get(edge.getResultId())))
                        .distinct()
                        .sorted(Comparator.comparing(ResultFacts::recordedAt).reversed())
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

    public Map<Long, Practice> practices(long workspaceId, Collection<ResultFacts> results) {
        return practicesById(
                workspaceId, results.stream().map(ResultFacts::practiceId).collect(Collectors.toSet()));
    }

    public Map<Long, Practice> practicesById(long workspaceId, Collection<Long> practiceIds) {
        return practices.findByWorkspaceIdAndIdIn(workspaceId, practiceIds).stream()
                .collect(Collectors.toMap(Practice::getId, Function.identity()));
    }

    public Map<UUID, Instant> practiceChangedAt(Map<UUID, List<ResultFacts>> evidenceByFeedback) {
        Map<Long, PracticeVersion> pinnedById = new HashMap<>();
        Map<Long, List<PracticeVersion>> versionsByPractice = new HashMap<>();
        evidenceByFeedback.values().stream()
                .flatMap(List::stream)
                .collect(Collectors.groupingBy(ResultFacts::workspaceId))
                .forEach((workspaceId, evidence) -> {
                    var pinnedIds = evidence.stream()
                            .map(ResultFacts::practiceVersionId)
                            .filter(Objects::nonNull)
                            .collect(Collectors.toSet());
                    if (pinnedIds.isEmpty()) return;
                    versions.findByWorkspaceIdAndIdIn(workspaceId, pinnedIds)
                            .forEach(version -> pinnedById.put(Objects.requireNonNull(version.getId()), version));
                    versions.findByWorkspaceIdAndPracticeIdInAndTriedFalseOrderByNumberAsc(
                                    workspaceId,
                                    evidence.stream()
                                            .map(ResultFacts::practiceId)
                                            .collect(Collectors.toSet()))
                            .forEach(version -> versionsByPractice
                                    .computeIfAbsent(
                                            Objects.requireNonNull(
                                                    version.getPractice().getId()),
                                            ignored -> new ArrayList<>())
                                    .add(version));
                });
        Map<UUID, Instant> changed = new LinkedHashMap<>();
        evidenceByFeedback.forEach((feedbackId, evidence) -> {
            Instant first = null;
            for (ResultFacts result : evidence) {
                Long pinnedId = result.practiceVersionId();
                var pinned = pinnedId == null ? null : pinnedById.get(pinnedId);
                if (pinned == null) {
                    continue;
                }
                var changedVersion = versionsByPractice.getOrDefault(result.practiceId(), List.of()).stream()
                        .filter(version -> version.getNumber() > pinned.getNumber())
                        .filter(version -> !version.getReviewDigest().equals(pinned.getReviewDigest()))
                        .findFirst();
                if (changedVersion.isPresent()
                        && (first == null || changedVersion.get().getCreatedAt().isBefore(first))) {
                    first = changedVersion.get().getCreatedAt();
                }
            }
            if (first != null) {
                changed.put(feedbackId, first);
            }
        });
        return changed;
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

    public Map<UUID, WorkResolution> workResolutions(
            long workspaceId,
            Collection<Feedback> feedback,
            Map<UUID, List<ResultFacts>> evidence,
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
        var later = basis
                .findLaterOpportunities(
                        workspaceId,
                        developers.toArray(Long[]::new),
                        practiceIds.toArray(Long[]::new),
                        oldest.get(),
                        now)
                .stream()
                .map(Result::facts)
                .toList();
        var allowed = visibility.permitsAll(workspaceId, later, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        // The check above already required current sources; the resolution reads no freshness of its own.
        var opportunities = views.viewsOnDemand(
                workspaceId,
                later.stream().filter(row -> allowed.contains(row.id())).toList());
        Map<UUID, WorkResolution> resolved = new LinkedHashMap<>();
        for (Feedback piece : withEvidence) {
            List<ResultFacts> support = evidence.get(piece.getId());
            if (support == null || support.isEmpty() || practiceChangedAt.containsKey(piece.getId())) {
                continue;
            }
            long practiceId = support.getFirst().practiceId();
            var current = opportunities.stream()
                    .filter(view -> view.result().practiceId() == practiceId)
                    .filter(view -> Objects.equals(view.result().developerId(), piece.getDeveloperId()))
                    .toList();
            resolved.put(
                    piece.getId(),
                    WorkResolution.Opportunities.of(current, Instant.EPOCH).resolve(piece.getCreatedAt()));
        }
        return resolved;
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
