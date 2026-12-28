package de.tum.cit.aet.hephaestus.reviews.scan;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmModelUnavailableException;
import de.tum.cit.aet.hephaestus.agentruns.gateway.GatewayLimits;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ReviewSpend;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelBudgets;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelStarts;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCancellationReason;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMethodVerifier;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewProperties;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ScanExecutionSnapshot;
import java.io.Serial;
import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "jobs", propagate = false)
public class ScanBudget {
    private final ReviewMethodVerifier methods;
    private final GatewayLimits gatewayLimits;
    private final RunModelUsage modelUsage;
    private final ReviewMemberAiPolicy policy;
    private final RunModelStarts admission;
    private final RunModelBudgets monthly;
    private final PracticeReviewProperties limits;

    /**
     * Whether the board review switch keeps the scan from every model. It comes before reuse and the budget; a read that fails
     * throws ({@link ReviewMemberAiPolicy#refusesBoardReview}).
     */
    public boolean refusesBoardReview(ScanExecutionSnapshot scan) {
        return policy.refusesBoardReview(
                scan.review().workspaceId(), scan.review().id());
    }

    /** @throws ScanBudgetNotChosenException while nobody has chosen the budget that pays for the next file */
    public boolean permits(ScanExecutionSnapshot scan, List<ReviewAssignmentSnapshot> selected) {
        try {
            // A mixed scan still stops on model loss, even if only programs remain for this file.
            if (scan.review().practices().stream()
                    .allMatch(p -> p.method().models().isEmpty())) return permitsPrograms(scan, selected);
            return permitsModel(scan, selected);
        } catch (LlmModelUnavailableException unavailable) {
            throw new ScanModelUnavailableException("The frozen scan model is unavailable", unavailable);
        } catch (ReviewMemberAiPolicy.SourceAttributionUnknown unattributed) {
            throw new ScanAttributionUnknownException(unattributed);
        }
    }

    static final class PermissionLost extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        final ReviewStopReason reason;

        PermissionLost(ReviewStopReason reason) {
            this.reason = reason;
        }
    }

    private boolean permitsPrograms(ScanExecutionSnapshot scan, List<ReviewAssignmentSnapshot> selected) {
        var workspaceId = scan.review().workspaceId();
        var reviewId = scan.review().id();
        if (!policy.permitsSharedWork(workspaceId, reviewId))
            throw new PermissionLost(ReviewStopReason.BOARD_REVIEWS_OFF);
        var cause = policy.suppressedAssignment(workspaceId, reviewId, selected);
        if (cause == ReviewJobCancellationReason.PERSON_ATTRIBUTION_UNKNOWN)
            throw new ReviewMemberAiPolicy.SourceAttributionUnknown();
        if (cause != null || !policy.permitsAi(workspaceId, reviewId, selected))
            throw new PermissionLost(ReviewStopReason.AUTHORITY_CHANGED);
        return true;
    }

    private boolean permitsModel(ScanExecutionSnapshot scan, List<ReviewAssignmentSnapshot> selected) {
        var workspaceId = scan.review().workspaceId();
        var reviewId = scan.review().id();
        var modelPractices = (int) selected.stream()
                .filter(a -> !a.practice().method().models().isEmpty())
                .count();
        var spent = spent(workspaceId, reviewId);
        if (!spent.priced())
            throw new ScanUsageUnverifiableException("The cost of earlier scan model calls is unverifiable");
        var assignmentIds = selected.stream().map(ReviewAssignmentSnapshot::id).toList();
        var route = policy.route(workspaceId, reviewId, assignmentIds)
                .orElseThrow(() -> new ScanModelUnavailableException("The frozen scan model is unavailable"));
        methods.requireReviewModel(selected, route);
        var review = admission.admit(route);
        if (!permitsMonthlySpend(scan, route.admittedAs(review))) return false;
        if (modelPractices == 0) return true;
        var calls = callCap(modelPractices);
        Integer contextWindow = review.contextWindow();
        if (contextWindow == null)
            throw new ScanModelUnavailableException("A budgeted scan requires a bounded model context");
        int input = contextWindow;
        var output = Objects.requireNonNullElse(review.maxOutputTokens(), input);
        if (input <= 0 || output <= 0)
            throw new ScanModelUnavailableException("The frozen scan model has no finite token bound");
        BigDecimal estimate = admission
                .cost(
                        review.price(),
                        Math.multiplyExact(calls, Math.min(input, gatewayLimits.maxRequestBytes())),
                        Math.multiplyExact(calls, output))
                .orElseThrow(() -> new ScanModelUnavailableException("A scan cannot reserve an unpriced model"))
                .add(BigDecimal.valueOf(calls).movePointLeft(6));
        return spent.cost().add(estimate).compareTo(scan.budgetUsd()) <= 0;
    }

    private boolean permitsMonthlySpend(ScanExecutionSnapshot scan, ModelRoute route) {
        var reason = monthly.verdict(scan.review().workspaceId(), route);
        if (reason == LlmBudgetBlockReason.UNPRICED_USAGE_BLOCKED)
            throw new ScanUsageUnverifiableException("The cost of earlier workspace model calls is unverifiable");
        if (reason == LlmBudgetBlockReason.NOT_CHOSEN)
            throw new ScanBudgetNotChosenException(route.funding().budgetNotChosenMessage());
        return reason == LlmBudgetBlockReason.NONE;
    }

    public long callCap(int practices) {
        return Math.multiplyExact((long) practices, limits.practiceModelCalls());
    }

    public ReviewSpend spent(long workspaceId, UUID reviewId) {
        return modelUsage.reviewSpend(workspaceId, reviewId);
    }
}
