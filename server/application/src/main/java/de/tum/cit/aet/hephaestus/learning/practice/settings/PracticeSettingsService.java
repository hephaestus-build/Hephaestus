package de.tum.cit.aet.hephaestus.learning.practice.settings;

import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.PreconditionFailedException;
import de.tum.cit.aet.hephaestus.platform.web.errors.PreconditionRequiredException;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Reads and changes what a workspace sets for all its practices. */
@Service
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PracticeSettingsService {

    private final PracticeSettingsRepository settings;
    private final WorkspaceQueries workspaces;
    private final OwnerScope owners;
    private final AuditLog configAudit;

    public PracticeSettingsDTO get(WorkspaceContext workspace) {
        return PracticeSettingsDTO.of(stored(workspace));
    }

    /**
     * The row of the workspace is locked before the settings are read. A send holds that row shared from the check of the
     * mode until the start of its write is recorded. So a change waits for a send that passes the check now, and no write
     * starts under the old mode after the change is saved.
     */
    @Transactional
    public PracticeSettingsDTO update(
            WorkspaceContext workspace,
            UpdatePracticeSettingsRequestDTO change,
            @Nullable EntityTagPrecondition precondition) {
        if (precondition == null) throw new PreconditionRequiredException();
        var _ = workspaces
                .findByIdForUpdate(workspace.id())
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspace.slug()));
        var current = stored(workspace);
        if (!precondition.matches(String.valueOf(current.getVersion()))) throw new PreconditionFailedException();
        var before = PracticeSettingsSnapshot.of(current);
        current.changeDefault(
                change.reset() != null && change.reset().contains(PracticeSettingsField.DEFAULT_FEEDBACK_MODE),
                change.defaultFeedbackMode(),
                change.workCopyEnabled());
        // The version of the answer is the one that the flush counted.
        settings.saveAndFlush(current);
        configAudit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.PRACTICE_REVIEW_SETTINGS,
                workspace.id(),
                workspace.id(),
                before,
                PracticeSettingsSnapshot.of(current)));
        return PracticeSettingsDTO.of(current);
    }

    private PracticeSettings stored(WorkspaceContext workspace) {
        owners.ofWorkspaceJob(workspace.id());
        return settings.findByWorkspaceId(workspace.id())
                .orElseThrow(() -> new IllegalStateException("The workspace has no row of practice settings"));
    }
}
