package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.organizations.workspaces.audit.WorkspaceAuditSnapshots;
import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.UpdateWorkspaceFeaturesRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceReviews;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class WorkspaceSettingsService implements WorkspaceReviews {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceSettingsService.class);

    private final WorkspaceRepository workspaceRepository;
    private final AuditLog configAudit;

    public boolean isAdminPasskeyRequired(Long workspaceId) {
        return requireWorkspace(workspaceId).isAdminPasskeyRequired();
    }

    @Transactional
    public void updatePasskeyPolicy(Long workspaceId, boolean required) {
        Workspace workspace = requireWorkspaceForUpdate(workspaceId);
        boolean previous = workspace.isAdminPasskeyRequired();
        workspace.setAdminPasskeyRequired(required);
        workspaceRepository.save(workspace);
        configAudit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.WORKSPACE_FEATURES,
                workspaceId,
                workspaceId,
                new WorkspaceAuditSnapshots.PasskeyPolicySnapshot(previous),
                new WorkspaceAuditSnapshots.PasskeyPolicySnapshot(required)));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void enableReviews(long workspaceId) {
        var workspace = requireWorkspaceForUpdate(workspaceId);
        if (!workspace.getFeatures().getPracticesEnabled())
            apply(workspaceId, workspace, new UpdateWorkspaceFeaturesRequestDTO(true, null, null, null));
    }

    /**
     * Turn practice reviews and their triggers on or off.
     * Null fields in the request DTO are ignored (PATCH semantics).
     *
     * @param workspaceId the workspace ID
     * @param request the feature flags to update (null fields are left unchanged)
     * @return the updated workspace
     */
    @Transactional
    public Workspace updateFeatures(Long workspaceId, UpdateWorkspaceFeaturesRequestDTO request) {
        return apply(workspaceId, requireWorkspaceForUpdate(workspaceId), request);
    }

    private Workspace apply(long workspaceId, Workspace workspace, UpdateWorkspaceFeaturesRequestDTO request) {
        var before = WorkspaceAuditSnapshots.FeaturesSnapshot.of(workspace.getFeatures());
        workspace.getFeatures().applyPatch(request);
        configAudit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.WORKSPACE_FEATURES,
                workspaceId,
                workspaceId,
                before,
                WorkspaceAuditSnapshots.FeaturesSnapshot.of(workspace.getFeatures())));

        log.info(
                "Updated workspace features: workspaceId={}, practices={}, autoTrigger={}, manualTrigger={},"
                        + " boardReviews={}",
                workspaceId,
                request.practicesEnabled(),
                request.practiceReviewEventEnabled(),
                request.practiceReviewRequestEnabled(),
                request.boardReviewsEnabled());
        return workspaceRepository.save(workspace);
    }

    private Workspace requireWorkspace(Long workspaceId) {
        return workspaceRepository
                .findById(workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceId.toString()));
    }

    /**
     * Each save waits for the one before it. Only changed columns are written, so a save that compared with older values
     * would write nothing for a value that another admin just changed, and still report it as saved.
     */
    private Workspace requireWorkspaceForUpdate(Long workspaceId) {
        return workspaceRepository
                .findByIdForUpdate(workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceId.toString()));
    }
}
