package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MembershipReviewSelection;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.requests.dto.MemberReviewReadinessDTO;
import de.tum.cit.aet.hephaestus.reviews.requests.dto.ReviewReadinessBlocker;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Whether the workspace reviews one member's work automatically, by the rules that decide it: the gate's workspace
 * checks for work activity ({@link ReviewGate}), the rollout scope and eligibility that review selection applies to
 * a subject, the member AI rule of review admission, and the practices the gate can select. It judges the member,
 * not a piece of work: the repository rollout, a practice's state filter and the work's own source are judged when
 * the work arrives.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MemberReviewReadinessService {
    private final WorkspaceQueries workspaces;
    private final ReviewGate gate;
    private final PracticeReviewCoverageService coverage;
    private final MembershipReviewSelection selection;
    private final MemberReviewAiReadiness ai;
    private final ReviewPracticeQueries practices;
    private final ItemDescriptorRegistry items;

    public MemberReviewReadinessDTO readiness(long workspaceId, long accountId) {
        var workspace = workspaces.findById(workspaceId).orElseThrow();
        var reviewing = reviewingPractices(workspaceId);
        var events =
                reviewing.stream().flatMap(List::stream).distinct().sorted().toList();
        return new MemberReviewReadinessDTO(blocker(workspace, accountId, !reviewing.isEmpty()), events);
    }

    private @Nullable ReviewReadinessBlocker blocker(ReviewWorkspace workspace, long accountId, boolean anyPractice) {
        var refusal = gate.refusal(workspace, ReviewOrigin.EVENT);
        boolean onRequestOnly = false;
        if (refusal.isPresent()) {
            var reason = refusal.orElseThrow().eventReason();
            if (reason == ReviewRequestReason.WORKSPACE_INACTIVE) return ReviewReadinessBlocker.WORKSPACE_INACTIVE;
            if (reason != ReviewRequestReason.GATE_WITHHELD
                    || !Boolean.TRUE.equals(workspace.features().requestReviewsEnabled()))
                return ReviewReadinessBlocker.REVIEWS_OFF;
            onRequestOnly = true;
        }
        // A requested review passes every rule below, so the automatic start is the last reason to name.
        var aiRefusal = ai.practiceReviewRefusal(workspace.id(), accountId).orElse(null);
        if (aiRefusal == ReviewAiRefusal.PERSON_ERASED) return ReviewReadinessBlocker.PERSON_ERASED;
        if (aiRefusal == ReviewAiRefusal.NO_AI) return ReviewReadinessBlocker.NO_AI;
        // Repository coverage is judged per piece of work: work without a repository, such as a Slack
        // thread, stays reviewable under any repository selection.
        if (!coverage.scope(workspace).admitsPerson(accountId)) return ReviewReadinessBlocker.OUTSIDE_REVIEW_SCOPE;
        if (!selection.eligibleAccountIds(workspace.id(), List.of(accountId)).contains(accountId))
            return ReviewReadinessBlocker.NOT_ELIGIBLE;
        if (aiRefusal == ReviewAiRefusal.IN_HOUSE_ONLY) return ReviewReadinessBlocker.NO_IN_HOUSE_MODEL;
        if (aiRefusal == ReviewAiRefusal.UNAVAILABLE) return ReviewReadinessBlocker.NO_MODEL;
        if (!anyPractice) return ReviewReadinessBlocker.NO_PRACTICE;
        return onRequestOnly ? ReviewReadinessBlocker.ON_REQUEST_ONLY : null;
    }

    /**
     * The practices the gate can select for a review about the person who did the work: reviewed by Hephaestus,
     * offered by their item kind, and with an About role. A practice of an item kind that no integration registers
     * reviews nothing.
     */
    private List<List<String>> reviewingPractices(long workspaceId) {
        return practices.inUse(workspaceId).stream()
                .flatMap(practice -> items.reviewable(practice.kind().value()).stream()
                        .flatMap(descriptor -> gate.selectable(practice, descriptor).stream())
                        .filter(definition -> definition.about() != null)
                        .map(definition -> definition.reviewOn().events().stream()
                                .map(event -> practice.kind().value() + "." + event)
                                .toList()))
                .toList();
    }
}
