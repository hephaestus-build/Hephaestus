package de.tum.cit.aet.hephaestus.practices.adapter;

import de.tum.cit.aet.hephaestus.core.redaction.TeamRedactionLock;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackCopyCleanupCustody;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspacePurgeContributor;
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
        custody.requireAcknowledged(ws, rows.workspaceFeedbackIds(ws));
        // The one team lock order (lock_team_redaction): every version and result lock before the first redaction.
        // Versions first, so a job that ends one waits for the purge; then the results in id order, as every redaction
        // takes them; then the redaction lock, right before the first team guidance revision or team message lock. A
        // deleted team review takes its discussion with it. Advice and team guidance go before the results they were
        // written from (ADR 0160).
        submitted.lockWorkspace(ws);
        rows.lockWorkspaceResults(ws);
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
