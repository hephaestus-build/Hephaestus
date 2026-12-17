package de.tum.cit.aet.hephaestus.practices.feedback;

import de.tum.cit.aet.hephaestus.core.privacy.spi.FeedbackRetentionProperties;
import de.tum.cit.aet.hephaestus.practices.feedback.decision.FeedbackDecision;
import de.tum.cit.aet.hephaestus.practices.feedback.decision.FeedbackDecisionRepository;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDecisionAction;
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

    /** The decision that withdrew this feedback, if the feedback is withdrawn now. */
    public Optional<FeedbackDecisionRepository.Visibility> withdrawal(long workspaceId, UUID feedbackId) {
        return decisions.findCurrentVisibilityForFeedbackIds(workspaceId, List.of(feedbackId)).stream()
                .filter(decision -> decision.getAction() == FeedbackDecisionAction.WITHDRAW)
                .findFirst();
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

    /**
     * The newest decision of one of these kinds that this account made on this feedback, also one that a later decision
     * has undone since.
     */
    public Optional<FeedbackDecision> lastBy(
            long workspaceId, UUID feedbackId, long accountId, Set<FeedbackDecisionAction> actions) {
        return lastBy(
                decisions.findByWorkspaceIdAndFeedbackIdOrderByDecidedAtDescIdDesc(workspaceId, feedbackId),
                accountId,
                actions);
    }

    /** {@link #lastBy(long, UUID, long, Set)} among decisions already read, newest first. */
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

    /**
     * Whether every withdrawal since the newest restore, by anyone, is this account's own. A restore by this account
     * then undoes no one else's withdrawal (CARD-COMMANDS § 11 G25).
     */
    public boolean onlyOwnWithdrawals(long workspaceId, UUID feedbackId, long accountId) {
        for (var decision :
                decisions.findByWorkspaceIdAndFeedbackIdOrderByDecidedAtDescIdDesc(workspaceId, feedbackId)) {
            if (decision.getAction() == FeedbackDecisionAction.RESTORE) return true;
            if (decision.getAction() == FeedbackDecisionAction.WITHDRAW
                    && !Objects.equals(decision.getActorAccountId(), accountId)) return false;
        }
        return true;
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
