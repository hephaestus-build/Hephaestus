package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.privacy.spi.FeedbackErasure;
import de.tum.cit.aet.hephaestus.reviews.runs.CalibrationPurge;
import de.tum.cit.aet.hephaestus.reviews.runs.SavedCaseErasure;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Deletes the recurring feedback of a purged workspace, and takes the locks of its versions, reviews and results, before
 * its connections end. The end of a connection locks the same reviews and results in a pass of its own.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class WorkspaceFeedbackPurgeAdapter implements WorkspacePurgeContributor {
    private final PracticesPrivacyRepository rows;
    private final Optional<CalibrationPurge> calibration;
    private final SavedCaseErasure cases;
    private final FeedbackErasure erasure;
    private final SubmittedVersions submitted;

    @Override
    public void deleteWorkspaceData(Long ws) {
        // The lock order of this step: versions, reviews, saved cases, results, then recurring feedback.
        // Versions first, so a job that ends one waits for the purge. Then the reviews in id order and the results in
        // id order, as result retention takes them: deleting the results first and the reviews later lets retention
        // hold a review and wait for a result, a deadlock. The results come in the order of every redaction.
        submitted.lockWorkspace(ws);
        rows.lockWorkspaceReviews(ws);
        calibration.ifPresent(c -> c.workspace(ws, true));
        cases.erase(ws, null, null);
        rows.lockWorkspaceChecks(ws);
        erasure.deleteWorkspaceFeedback(ws);
    }

    /** Before the end of the connections, which is at -300. */
    @Override
    public int getOrder() {
        return -310;
    }
}
