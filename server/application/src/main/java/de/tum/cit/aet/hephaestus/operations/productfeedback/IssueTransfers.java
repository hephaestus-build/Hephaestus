package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionResult;
import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

/** Moves an issue for a request that shows the result at once ({@link FileIssueAdapter.Move}). */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class IssueTransfers {
    private final ActionExecutor executor;
    private final ProductFeedbackIssues issues;
    private final DestinationSettings destinations;

    /** The private repository that can take the public issue, as GitHub answers now. */
    ProductFeedbackIssues.Repository target(IssuePlace place) {
        var from = issues.repository(place.repository())
                .orElseThrow(() -> MyReportsService.conflict("The public repository is unreachable."));
        var to = destinations
                .current()
                .reachPrivateRepository(issues)
                .filter(ProductFeedbackIssues.Repository::isPrivate)
                .orElseThrow(() -> MyReportsService.conflict("The private repository is unreachable or not private."));
        if (from.id() == to.id()) throw MyReportsService.conflict("The public and private repositories are the same.");
        return to;
    }

    /** The result of the attempt; empty when the action cannot run now, and the outbox runs it later. */
    Optional<ActionResult> run(UUID move) {
        try {
            return executor.runNow(move);
        } catch (DataIntegrityViolationException running) {
            // The report's lane holds one running action at a time (ux_agent_action_lane_executing).
            return Optional.empty();
        }
    }
}
