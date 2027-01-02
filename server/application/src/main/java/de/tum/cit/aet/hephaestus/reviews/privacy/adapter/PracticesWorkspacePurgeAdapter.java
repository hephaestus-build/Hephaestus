package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import de.tum.cit.aet.hephaestus.ai.budgets.runtime.DeletedReviewCalls;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionChecks;
import de.tum.cit.aet.hephaestus.reviews.runs.RuntimeControls;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PracticesWorkspacePurgeAdapter implements WorkspacePurgeContributor {
    private final Optional<RuntimeControls> controls;
    private final PracticesPrivacyRepository rows;
    private final DeletedReviewCalls calls;
    private final CriterionChecks answers;

    @Override
    public void deleteWorkspaceData(Long ws) {
        // Deleting items cascades to review_occasion so a personal space purge can keep its account owner bound.
        // The personal cleanup runs earlier and deletes every personal row of the workspace, so the review deletion
        // cascades into no personal row (transactions.mdx § 6).
        // WorkspaceFeedbackPurgeAdapter ran first in the same transaction. It deleted the recurring feedback, and it
        // holds the
        // versions, the reviews and the results.
        controls.ifPresent(c -> c.eraseBeforeDeletion(ws, null));
        calls.settle(ws, rows.lockWorkspaceReviews(ws));
        rows.deleteWorkspaceMembers(ws);
        rows.deleteWorkspaceChecks(ws);
        rows.deleteWorkspaceProblems(ws);
        answers.deleteFindings(ws);
        rows.deleteWorkspaceReviews(ws);
        rows.deleteWorkspaceBatches(ws);
        rows.deleteWorkspaceSchedules(ws);
    }

    @Override
    public int getOrder() {
        return -100;
    }
}
