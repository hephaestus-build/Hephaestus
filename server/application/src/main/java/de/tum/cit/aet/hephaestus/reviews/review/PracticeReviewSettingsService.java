package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeReviewVolumeQuery;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.practices.FeedbackModeChoice;
import de.tum.cit.aet.hephaestus.workspaces.review.PracticeReviewPreconditionRequiredException;
import de.tum.cit.aet.hephaestus.workspaces.review.PracticeReviewSettingsDTO;
import de.tum.cit.aet.hephaestus.workspaces.review.PracticeReviewSnapshot;
import de.tum.cit.aet.hephaestus.workspaces.review.StalePracticeReviewSettingsException;
import de.tum.cit.aet.hephaestus.workspaces.review.UpdatePracticeReviewSettingsRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.review.WorkspaceReviewDefaults;
import de.tum.cit.aet.hephaestus.workspaces.review.dto.WorkspaceReviewScopeDTO;
import de.tum.cit.aet.hephaestus.workspaces.settings.PracticeDeliveryStatus;
import de.tum.cit.aet.hephaestus.workspaces.settings.PracticeReviewField;
import de.tum.cit.aet.hephaestus.workspaces.settings.PracticeReviewPolicy;
import de.tum.cit.aet.hephaestus.workspaces.settings.WorkspaceReviewScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackMode;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceCommands;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads and writes a workspace's practice-review policy overrides, resolving each knob against the
 * fleet default in {@link PracticeReviewProperties}.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PracticeReviewSettingsService {

    private final WorkspaceQueries workspaceRepository;
    private final WorkspaceCommands workspaceCommands;
    private final PracticeReviewProperties reviewProperties;
    private final ConfigAuditPort configAudit;
    private final PracticeReviewCoverageService coverageService;
    private final PracticeReviewVolumeQuery volumeQuery;

    public PracticeReviewSettingsDTO getSettings(WorkspaceContext workspaceContext) {
        return toView(requireWorkspace(workspaceContext));
    }

    public PracticeReviewScopePreviewDTO previewCoverage(
            WorkspaceContext workspaceContext, WorkspaceReviewScopeDTO proposed) {
        ReviewWorkspace workspace = requireWorkspace(workspaceContext);
        return coverageService.preview(
                workspace, coverageService.fromWire(workspaceContext.id(), proposed), recentVolume(workspace));
    }

    @Transactional
    public PracticeReviewSettingsDTO updatePracticeReview(
            WorkspaceContext workspaceContext,
            UpdatePracticeReviewSettingsRequestDTO req,
            @Nullable EntityTagPrecondition precondition) {
        FeedbackModeChoice.requireOffered(req.defaultFeedbackMode());
        ReviewWorkspace workspace = requireWorkspaceForUpdate(workspaceContext);
        PracticeReviewPolicy settings = workspace.reviewSettings();
        if (precondition == null) {
            throw new PracticeReviewPreconditionRequiredException();
        }
        if (!precondition.matches(Long.toString(settings.configVersion()))) {
            throw new StalePracticeReviewSettingsException();
        }
        var beforeScope = coverageService.scope(workspace);
        PracticeReviewSnapshot before =
                PracticeReviewSnapshot.of(settings, beforeScope, coverageService.generatedPaths(workspace));
        // Reset-to-inherit first, then the value patch, so a field can be reset and re-set in one request.
        settings = settings.reset(req.reset()).applyPatch(req.deliverToMerged(), req.cooldownMinutes());
        workspace = workspace.withReviewSettings(settings);
        if (req.reset() != null && req.reset().contains(PracticeReviewField.REVIEW_SCOPE)) {
            workspace = coverageService.replace(workspace, WorkspaceReviewScope.ALL);
        }
        if (req.reviewScope() != null) {
            workspace = coverageService.replace(
                    workspace, coverageService.fromWire(workspaceContext.id(), req.reviewScope()));
        }
        if (req.generatedPaths() != null) {
            coverageService.patchGeneratedPaths(workspace, req.generatedPaths());
        }
        settings = workspace
                .reviewSettings()
                .applyRollout(null, null, req.deliveryStatus())
                .applyDefaultFeedbackMode(
                        req.defaultFeedbackMode() == null
                                ? null
                                : req.defaultFeedbackMode().name())
                .applyWorkCopyEnabled(req.workCopyEnabled());
        // A copy on the work follows a stored default mode. An admin who turns it on over no stored mode chooses the
        // mode that the default already resolved to.
        if (Boolean.TRUE.equals(req.workCopyEnabled()) && settings.defaultFeedbackMode() == null) {
            settings = settings.applyDefaultFeedbackMode(
                    WorkspaceReviewDefaults.UNSET.defaultFeedbackMode().name());
        }
        workspace = workspace.withReviewSettings(settings);
        var afterScope = coverageService.scope(workspace);
        PracticeReviewSnapshot after =
                PracticeReviewSnapshot.of(settings, afterScope, coverageService.generatedPaths(workspace));
        boolean paused = !before.deliveryStatus().equals(after.deliveryStatus())
                && settings.deliveryStatus() == PracticeDeliveryStatus.PAUSED;
        settings = workspaceCommands.saveReviewPolicy(workspace.id(), settings, paused);
        workspace = workspace.withReviewSettings(settings);
        if (paused) after = PracticeReviewSnapshot.of(settings, afterScope, coverageService.generatedPaths(workspace));
        configAudit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.PRACTICE_REVIEW_SETTINGS,
                workspaceContext.id(),
                workspaceContext.id(),
                before,
                after));
        return toView(workspace);
    }

    private ReviewWorkspace requireWorkspace(WorkspaceContext workspaceContext) {
        return workspaceRepository
                .findById(workspaceContext.id())
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceContext.slug()));
    }

    /**
     * Locking variant for the audited write: unserialized, two concurrent PATCHes snapshot the same
     * prior state and the audit trail records a transition the second write silently reverts.
     */
    private ReviewWorkspace requireWorkspaceForUpdate(WorkspaceContext workspaceContext) {
        return workspaceRepository
                .findByIdForUpdate(workspaceContext.id())
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceContext.slug()));
    }

    private PracticeReviewSettingsDTO toView(ReviewWorkspace workspace) {
        PracticeReviewPolicy s = workspace.reviewSettings();
        WorkspaceReviewDefaults defaults = WorkspaceReviewDefaults.of(s);
        int recentVolume = recentVolume(workspace);
        return new PracticeReviewSettingsDTO(
                EntityTagPrecondition.format(Long.toString(s.configVersion())),
                Long.toString(s.rolloutRevision()),
                s.resolveDeliverToMerged(reviewProperties.deliverToMerged()),
                s.resolveCooldownMinutes(reviewProperties.cooldownMinutes()),
                s.deliverToMerged(),
                s.cooldownMinutes(),
                coverageService.wireScope(workspace),
                s.deliveryStatus(),
                coverageService.summary(workspace, recentVolume),
                defaults.defaultFeedbackMode(),
                s.defaultFeedbackMode() == null ? null : FeedbackMode.valueOf(s.defaultFeedbackMode()),
                defaults.workCopyEnabled(),
                coverageService.generatedPaths(workspace));
    }

    private int recentVolume(ReviewWorkspace workspace) {
        return volumeQuery.countSince(
                workspace.id(),
                Instant.now().minus(PracticeReviewCoverageService.ESTIMATE_WINDOW_DAYS, ChronoUnit.DAYS));
    }
}
