package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.workspaces.audit.WorkspaceAuditSnapshots;
import de.tum.cit.aet.hephaestus.workspaces.dto.UpdateWorkspaceFeaturesRequestDTO;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class WorkspaceSettingsService {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceSettingsService.class);

    private final WorkspaceRepository workspaceRepository;
    private final AuditLog configAudit;

    @Transactional
    public Workspace updateName(Long workspaceId, String displayName) {
        Workspace workspace = requireWorkspaceForUpdate(workspaceId);
        String previous = workspace.getDisplayName();
        if (previous.equals(displayName)) {
            return workspace;
        }
        workspace.setDisplayName(displayName);
        configAudit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.WORKSPACE_FEATURES,
                workspaceId,
                workspaceId,
                new WorkspaceAuditSnapshots.NameSnapshot(previous),
                new WorkspaceAuditSnapshots.NameSnapshot(displayName)));
        return workspaceRepository.save(workspace);
    }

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

    @Transactional
    public Workspace updatePublicActivity(Long workspaceId, PublicActivityChoice choice) {
        Workspace workspace = requireWorkspaceForUpdate(workspaceId);
        // A page that is off has no choices, so publishing again starts from "not listed" and "not named".
        boolean published =
                choice.enabled() != null ? choice.enabled() : Boolean.TRUE.equals(workspace.getPublicActivityEnabled());
        Boolean publicActivityEnabled = published;
        boolean searchEngines = published
                && (choice.allowSearchEngines() != null
                        ? choice.allowSearchEngines()
                        : workspace.isPublicActivitySearchEngines());
        boolean withoutAccount = published
                && (choice.contributorsWithoutAccount() != null
                        ? choice.contributorsWithoutAccount()
                        : workspace.isPublicActivityContributorsWithoutAccount());
        var beforeVis = new WorkspaceAuditSnapshots.VisibilitySnapshot(
                workspace.getPublicActivityEnabled(),
                workspace.isPublicActivitySearchEngines(),
                workspace.isPublicActivityContributorsWithoutAccount());
        workspace.setPublicActivityEnabled(publicActivityEnabled);
        workspace.setPublicActivitySearchEngines(searchEngines);
        workspace.setPublicActivityContributorsWithoutAccount(withoutAccount);
        configAudit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.WORKSPACE_VISIBILITY,
                workspaceId,
                workspaceId,
                beforeVis,
                new WorkspaceAuditSnapshots.VisibilitySnapshot(publicActivityEnabled, searchEngines, withoutAccount)));
        log.info("Updated public activity: workspaceId={}, enabled={}", workspaceId, publicActivityEnabled);
        return workspaceRepository.save(workspace);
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
        Workspace workspace = requireWorkspaceForUpdate(workspaceId);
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
