package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.mentor.feedback.page.FeedbackClosure;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.PracticePageFeedbackBasis;
import de.tum.cit.aet.hephaestus.mentor.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.response.FeedbackResponses;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.reviews.result.trend.WorkResolution;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@ConditionalOnServerRole
public class PreviousPracticePageFeedback {

    private final FeedbackRepository feedbackRepository;
    private final PracticePageFeedbackBasis basis;
    private final FeedbackResponseRepository responses;
    private final FeedbackVisibilityService visibility;
    private final Practices practices;

    public record Previous(
            UUID id,
            Instant preparedAt,
            @Nullable Instant closedAt,
            boolean withdrawn,
            @Nullable Instant deliveryClosedAt) {
        public Previous(UUID id, Instant preparedAt, @Nullable Instant closedAt, boolean withdrawn) {
            this(id, preparedAt, closedAt, withdrawn, closedAt);
        }

        public boolean isOpen() {
            return closedAt == null && !withdrawn;
        }

        public Instant nextEvidenceSince(Instant windowStart) {
            Instant leftOff = closedAt == null ? preparedAt : closedAt;
            return leftOff.isAfter(windowStart) ? leftOff : windowStart;
        }

        public Instant deliveryEvidenceSince() {
            return deliveryClosedAt == null ? preparedAt : deliveryClosedAt;
        }
    }

    @Transactional(readOnly = true)
    public Optional<Previous> find(
            long workspaceId, long developerId, String practiceSlug, Instant now, @Nullable Instant answerAsOf) {
        var practice =
                practices.bySlug(workspaceId, practiceSlug, null).stream().findFirst();
        if (practice.isEmpty()) return Optional.empty();
        var previous = feedbackRepository.findLatestPracticePage(
                workspaceId, developerId, practice.get().id(), practice.get().stoppedAt());
        if (previous.isEmpty()) {
            return Optional.empty();
        }
        var feedback = previous.getFirst();
        var evidence = basis.visibleEvidence(workspaceId, List.of(feedback.getId()));
        if (!evidence.containsKey(feedback.getId())) {
            return Optional.empty();
        }
        var changedAt = basis.practiceChangedAt(evidence);
        var work = basis.workResolutions(workspaceId, List.of(feedback), evidence, changedAt, now)
                .getOrDefault(feedback.getId(), WorkResolution.NONE);
        var answer = answerAsOf == null
                ? null
                : responses
                        .findCurrentBefore(workspaceId, feedback.getId(), answerAsOf)
                        .map(FeedbackResponses::dto)
                        .orElse(null);
        var closure = FeedbackClosure.of(work.resolvedAt(), null, changedAt.get(feedback.getId()));
        var deliveryClosure = FeedbackClosure.of(
                work.resolvedAt(),
                PracticePageFeedbackBasis.resolvedByDeveloperAt(answer),
                changedAt.get(feedback.getId()));
        return Optional.of(new Previous(
                feedback.getId(),
                feedback.getCreatedAt(),
                closure == null ? null : closure.at(),
                visibility.withdrawn(workspaceId, feedback.getId()),
                deliveryClosure == null ? null : deliveryClosure.at()));
    }
}
