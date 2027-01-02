package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.PreconditionFailedException;
import de.tum.cit.aet.hephaestus.platform.web.errors.PreconditionRequiredException;
import de.tum.cit.aet.hephaestus.reviews.requests.PracticeReviewScopePreviewDTO;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewSettings;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewSettingsDTO;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewSettingsRepository;
import de.tum.cit.aet.hephaestus.reviews.requests.UpdateReviewSettingsRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.requests.WorkspaceReviewScopeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.spi.PracticeReviewVolumeQuery;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReviewSettingsService {

    private final WorkspaceQueries workspaceRepository;
    private final ReviewSettingsRepository settings;
    private final OwnerScope owners;
    private final AuditLog configAudit;
    private final PracticeReviewCoverageService coverageService;
    private final PracticeReviewVolumeQuery volumeQuery;
    private final ReviewPermission permission;

    public ReviewSettingsDTO getSettings(WorkspaceContext workspaceContext) {
        var workspace = requireWorkspace(workspaceContext);
        owners.ofWorkspaceJob(workspace.id());
        return toView(workspace, settings.findByWorkspaceId(workspace.id()).orElseThrow());
    }

    public PracticeReviewScopePreviewDTO previewCoverage(
            WorkspaceContext workspaceContext, WorkspaceReviewScopeDTO proposed) {
        ReviewWorkspace workspace = requireWorkspace(workspaceContext);
        return coverageService.preview(
                workspace, coverageService.fromWire(workspaceContext.id(), proposed), recentVolume(workspace));
    }

    @Transactional
    public ReviewSettingsDTO update(
            WorkspaceContext workspaceContext,
            UpdateReviewSettingsRequestDTO req,
            @Nullable EntityTagPrecondition precondition) {
        if (precondition == null) throw new PreconditionRequiredException();
        var workspace = requireWorkspaceForUpdate(workspaceContext);
        owners.ofWorkspaceJob(workspace.id());
        var current = settings.hold(workspace.id()).orElseThrow();
        if (!precondition.matches(Long.toString(current.getVersion()))) throw new PreconditionFailedException();
        var beforeScope = coverageService.scope(workspace);
        var before = new ReviewSnapshot(beforeScope, coverageService.generatedPaths(workspace));
        var scope = beforeScope;
        if (req.reviewScope() != null) {
            scope = coverageService.fromWire(workspace.id(), req.reviewScope());
            coverageService.replace(workspace, scope);
        }
        if (req.generatedPaths() != null) coverageService.patchGeneratedPaths(workspace, req.generatedPaths());
        current.recordChange(scope);
        settings.flush();
        var after = new ReviewSnapshot(coverageService.scope(workspace), coverageService.generatedPaths(workspace));
        configAudit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.PRACTICE_REVIEW_SETTINGS,
                workspaceContext.id(),
                workspaceContext.id(),
                before,
                after));
        return toView(workspace, current);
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

    private ReviewSettingsDTO toView(ReviewWorkspace workspace, ReviewSettings s) {
        int recentVolume = recentVolume(workspace);
        return new ReviewSettingsDTO(
                EntityTagPrecondition.format(Long.toString(s.getVersion())),
                coverageService.wireScope(workspace),
                coverageService.summary(workspace, recentVolume),
                coverageService.generatedPaths(workspace),
                Boolean.TRUE.equals(workspace.features().practicesEnabled()),
                !permission.enabled());
    }

    private int recentVolume(ReviewWorkspace workspace) {
        return volumeQuery.countSince(
                workspace.id(),
                Instant.now().minus(PracticeReviewCoverageService.ESTIMATE_WINDOW_DAYS, ChronoUnit.DAYS));
    }
}
