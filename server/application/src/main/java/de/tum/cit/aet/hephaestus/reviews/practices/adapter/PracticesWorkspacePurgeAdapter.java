package de.tum.cit.aet.hephaestus.reviews.practices.adapter;

import de.tum.cit.aet.hephaestus.core.redaction.TeamRedactionLock;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.FeedbackCopyCleanupCustody;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PracticesWorkspacePurgeAdapter implements WorkspacePurgeContributor {
    private final PracticesPrivacyRepository rows;
    private final FeedbackCopyCleanupCustody custody;
    private final SubmittedVersions submitted;
    private final TeamRedactionLock redaction;

    @Override
    public void deleteWorkspaceData(Long ws) {
        // The lock order of this step: versions, reviews, results, feedback and its copies, then the redaction lock
        // (lock_team_redaction).
        // The mentor cleanup runs earlier and deletes every mentor row of the workspace, so the review deletion
        // cascades into no mentor row (transactions.mdx § 6).
        // The Outline and connection cleanups run earlier in the same transaction and lock reviews and results in
        // their own passes, so this order alone does not keep a purge out of a cycle with retention there.
        // Versions first, so a job that ends one waits for the purge. Then the reviews in id order and the results in
        // id order, as result retention takes them: deleting the results first and the reviews later lets retention
        // hold a review and wait for a result, a deadlock. The results come in the order of every redaction. The
        // feedback and its copies come after the results, as every eraser takes them. Then the redaction lock, right
        // before the first team guidance revision or team message lock. A deleted team review takes its discussion
        // with it. Advice and team guidance go before the results they were written from (ADR 0160).
        submitted.lockWorkspace(ws);
        rows.lockWorkspaceReviews(ws);
        rows.lockWorkspaceResults(ws);
        custody.requireAcknowledged(ws, rows.workspaceFeedbackIds(ws));
        rows.deleteWorkspaceAdvice(ws);
        if (rows.hasTeamGuidanceText(ws) || rows.hasTeamReview(ws)) {
            redaction.take(TeamRedactionLock.Taker.WORKSPACE_PURGE);
        }
        rows.deleteWorkspaceTeamAdvice(ws);
        rows.deleteWorkspaceFeedback(ws);
        rows.deleteWorkspaceGrowthPoints(ws);
        rows.deleteWorkspaceMembers(ws);
        rows.deleteWorkspaceResults(ws);
        rows.deleteWorkspaceReviews(ws);
        rows.deleteWorkspaceBatches(ws);
        rows.deleteWorkspaceSchedules(ws);
        rows.deleteWorkspaceSetups(ws);
        rows.deferConstraints();
        rows.deleteWorkspaceVersions(ws);
        rows.deleteWorkspacePractices(ws);
        rows.deleteWorkspaceGroups(ws);
        rows.deleteWorkspacePracticeRepository(ws);
    }

    @Override
    public int getOrder() {
        return -100;
    }
}
