package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.FeedbackRetentionProperties;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.mentor.feedback.decision.FeedbackDecision;
import de.tum.cit.aet.hephaestus.mentor.feedback.decision.FeedbackDecisionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class FeedbackVisibilityService {

    private final FeedbackDecisionRepository decisions;
    private final FeedbackRepository feedback;
    private final FeedbackRetentionProperties retention;
    private final Clock clock;

    /**
     * Which of {@code feedbackIds} today's readers show (ADR 0167 decision 3), for a reader that a conversation calls
     * directly and that may therefore not read reviews or results itself.
     */
    public Set<UUID> shown(long workspaceId, Collection<UUID> feedbackIds) {
        return feedbackIds.isEmpty() ? Set.of() : Set.copyOf(feedback.findShownIds(workspaceId, feedbackIds));
    }

    public boolean withdrawn(long workspaceId, UUID feedbackId) {
        return decisions.findCurrentVisibilityForFeedbackIds(workspaceId, List.of(feedbackId)).stream()
                .anyMatch(decision -> decision.getAction() == FeedbackDecisionAction.WITHDRAW);
    }

    /**
     * Whether the quiet-edit lineage of {@code feedbackId} is closed to quiet edits: its oldest revision passed the
     * retention cutoff that deletes feedback (ADR 0184 rule 5), or a deleted predecessor cut it. A review then posts new
     * feedback instead.
     */
    public boolean closedToEdits(long workspaceId, UUID feedbackId) {
        return Boolean.TRUE.equals(feedback.lineageStartedBy(
                workspaceId, feedbackId, clock.instant().minus(retention.feedbackRetention())));
    }

    /** The newest of these decisions that this account made, also one that a later decision has undone since. */
    static Optional<FeedbackDecision> lastBy(
            List<FeedbackDecision> newestFirst, long accountId, Set<FeedbackDecisionAction> actions) {
        return newestFirst.stream()
                .filter(decision -> Objects.equals(decision.getActorAccountId(), accountId)
                        && actions.contains(decision.getAction()))
                .findFirst();
    }

    /** Every decision on each of these pieces of feedback, newest first; one without a decision has no entry. */
    public Map<UUID, List<FeedbackDecision>> history(long workspaceId, Collection<UUID> feedbackIds) {
        if (feedbackIds.isEmpty()) {
            return Map.of();
        }
        return decisions.findByWorkspaceIdAndFeedbackIdInOrderByDecidedAtDescIdDesc(workspaceId, feedbackIds).stream()
                .collect(Collectors.groupingBy(FeedbackDecision::getFeedbackId));
    }

    public Map<UUID, Instant> withdrawnAt(long workspaceId, Collection<UUID> feedbackIds) {
        if (feedbackIds.isEmpty()) {
            return Map.of();
        }
        return decisions.findCurrentVisibilityForFeedbackIds(workspaceId, feedbackIds).stream()
                .filter(row -> row.getAction() == FeedbackDecisionAction.WITHDRAW)
                .collect(Collectors.toMap(row -> row.getFeedbackId(), row -> row.getDecidedAt()));
    }
}
