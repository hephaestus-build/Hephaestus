package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.privacy.spi.FeedbackErasure;
import de.tum.cit.aet.hephaestus.reviews.runs.CalibrationCleanup;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Deletes the feedback of a purged workspace before its connections end. The end of a connection deletes the feedback
 * about its work too, but it refuses a comment whose arrival nobody could prove. Nobody can prove that in a purge, so
 * here only a write that runs now stops the deletion.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class WorkspaceFeedbackPurgeAdapter implements WorkspacePurgeContributor {
    private final PracticesPrivacyRepository rows;
    private final Optional<CalibrationCleanup> calibration;
    private final FeedbackErasure erasure;
    private final SubmittedVersions submitted;

    @Override
    public void deleteWorkspaceData(Long ws) {
        // The lock order of this step: versions, reviews, saved cases, results, then feedback and its copies.
        // Versions first, so a job that ends one waits for the purge. Then the reviews in id order and the results in
        // id order, as result retention takes them: deleting the results first and the reviews later lets retention
        // hold a review and wait for a result, a deadlock. The results come in the order of every redaction. The
        // feedback and its copies come after the results, as every eraser takes them.
        submitted.lockWorkspace(ws);
        rows.lockWorkspaceReviews(ws);
        calibration.ifPresent(c -> c.workspace(ws, true));
        rows.eraseWorkspaceCases(ws);
        rows.lockWorkspaceChecks(ws);
        erasure.requireWorkspaceAcknowledged(ws);
        erasure.deleteWorkspaceFeedback(ws);
    }

    /** Before the end of the connections, which is at -300. */
    @Override
    public int getOrder() {
        return -310;
    }
}
