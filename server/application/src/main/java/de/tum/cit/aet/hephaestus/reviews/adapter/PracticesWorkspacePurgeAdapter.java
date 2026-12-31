package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.aimodels.runtime.DeletedReviewCalls;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.CalibrationCleanup;
import de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeControls;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackErasure;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeContributor;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PracticesWorkspacePurgeAdapter implements WorkspacePurgeContributor {
    private final Optional<RuntimeControls> controls;
    private final PracticesPrivacyRepository rows;
    private final Optional<CalibrationCleanup> calibration;
    private final FeedbackErasure erasure;
    private final SubmittedVersions submitted;
    private final DeletedReviewCalls calls;

    @Override
    public void deleteWorkspaceData(Long ws) {
        // Deleting items cascades to review_occasion so a personal space purge can keep its account owner bound.
        // The lock order of this step: versions, reviews, results, then feedback and its copies.
        // The mentor cleanup runs earlier and deletes every mentor row of the workspace, so the review deletion
        // cascades into no mentor row (transactions.mdx § 6).
        // The end of each connection runs earlier in the same transaction and locks reviews and results in its own
        // pass,
        // so this order alone does not keep a purge out of a cycle with retention there.
        // Versions first, so a job that ends one waits for the purge. Then the reviews in id order and the results in
        // id order, as result retention takes them: deleting the results first and the reviews later lets retention
        // hold a review and wait for a result, a deadlock. The results come in the order of every redaction. The
        // feedback and its copies come after the results, as every eraser takes them.
        submitted.lockWorkspace(ws);
        controls.ifPresent(c -> c.eraseBeforeDeletion(ws, null));
        calls.settle(ws, rows.lockWorkspaceReviews(ws));
        calibration.ifPresent(c -> c.workspace(ws, true));
        rows.eraseWorkspaceCases(ws);
        rows.lockWorkspaceResults(ws);
        erasure.requireWorkspaceAcknowledged(ws);
        erasure.deleteWorkspaceFeedback(ws);
        rows.deleteWorkspaceMembers(ws);
        rows.deleteWorkspaceResults(ws);
        rows.deleteWorkspaceProblems(ws);
        rows.deleteWorkspaceReviews(ws);
        rows.deleteWorkspaceBatches(ws);
        rows.deleteWorkspaceSchedules(ws);
    }

    @Override
    public int getOrder() {
        return -100;
    }
}
