package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery.FeedbackSendStateMachine;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackChecks;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
@RequiredArgsConstructor
@ConditionalOnServerRole
public class FeedbackDeliveryPolicy {
    private final FeedbackRepository feedback;
    private final FeedbackOutcomes outcomes;
    private final FeedbackCopyRepository copies;
    private final FeedbackGate gate;

    /** Checks the pieces of one workspace with one gate read and records each answer, keyed by feedback id. */
    public Map<UUID, FeedbackCheck> checkAll(long workspaceId, List<Feedback> rows, FeedbackCheckStage stage) {
        var checks = gate.evaluateAll(workspaceId, rows, stage);
        rows.forEach(row -> {
            var check = checks.get(row.getId());
            if (check != null) record(row, check);
        });
        return checks;
    }

    private void record(Feedback row, FeedbackCheck check) {
        Map<FeedbackCheckStage, FeedbackChecks> checks = new EnumMap<>(FeedbackCheckStage.class);
        checks.putAll(row.getChecks());
        checks.put(check.stage(), new FeedbackChecks(List.of(check), check.checkedAt()));
        feedback.updateChecks(row.getWorkspaceId(), row.getId(), checks);
        row.setChecks(Map.copyOf(checks));
    }

    public void withhold(Feedback row, FeedbackStopReason reason) {
        copies.withholdPlanned(row.getWorkspaceId(), row.getId(), reason.name());
        var children = copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(row.getWorkspaceId(), row.getId());
        var projection = FeedbackSendStateMachine.project(row, children, reason);
        outcomes.update(row, projection.state(), projection.stopReason(), projection.deliveredAt());
    }

    /**
     * Ends the unsent copies of feedback whose place on the work newer feedback took. They keep no reason of their own:
     * the later generation in their lane is the reason. Feedback without a post is then replaced.
     */
    public void replaceUnsent(Feedback row) {
        long workspaceId = row.getWorkspaceId();
        copies.restoreUnsent(workspaceId, row.getId());
        copies.withholdPlanned(workspaceId, row.getId(), null);
        var children = copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspaceId, row.getId());
        if (row.getDeliveredAt() == null && children.stream().allMatch(copy -> copy.getPostedAt() == null)) {
            outcomes.update(row, FeedbackState.REPLACED, null, null);
            return;
        }
        var projection = FeedbackSendStateMachine.project(row, children);
        outcomes.update(row, projection.state(), projection.stopReason(), projection.deliveredAt());
    }
}
