package de.tum.cit.aet.hephaestus.mentoring.settings;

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

/** Reads and changes what a workspace sets for the sending of its feedback. */
@Service
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class FeedbackSettingsService {

    private final FeedbackSettingsRepository settings;
    private final WorkspaceQueries workspaces;
    private final OwnerScope owners;
    private final AuditLog audit;

    public FeedbackSettingsDTO get(WorkspaceContext workspace) {
        return FeedbackSettingsDTO.of(stored(workspace));
    }

    /**
     * The row of the workspace is locked before the settings are read. A send that begins a new copy holds that row
     * shared from the check of the setting until the start of the copy is recorded. So a change waits for such a send,
     * and after the pause is saved, no such send begins a copy. A copy in a conversation is claimed without this lock.
     */
    @Transactional
    public FeedbackSettingsDTO update(
            WorkspaceContext workspace,
            UpdateFeedbackSettingsRequestDTO change,
            @Nullable EntityTagPrecondition precondition) {
        if (precondition == null) throw new PreconditionRequiredException();
        var _ = workspaces
                .findByIdForUpdate(workspace.id())
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspace.slug()));
        var current = stored(workspace);
        if (!precondition.matches(String.valueOf(current.getVersion()))) throw new PreconditionFailedException();
        var before = FeedbackSettingsSnapshot.of(current);
        if (change.deliveryStatus() != null) current.changeDelivery(change.deliveryStatus());
        // The version of the answer is the one that the flush counted.
        settings.saveAndFlush(current);
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.PRACTICE_REVIEW_SETTINGS,
                workspace.id(),
                workspace.id(),
                before,
                FeedbackSettingsSnapshot.of(current)));
        return FeedbackSettingsDTO.of(current);
    }

    private FeedbackSettings stored(WorkspaceContext workspace) {
        owners.ofWorkspaceJob(workspace.id());
        return settings.findByWorkspaceId(workspace.id())
                .orElseThrow(() -> new IllegalStateException("The workspace has no row of feedback settings"));
    }
}
