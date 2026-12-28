package de.tum.cit.aet.hephaestus.practices.practice;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.practices.contract.DraftErasure;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeDeletion;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Deletes a draft practice with its trials, or a practice without review history. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PracticeRemoval {
    private final PracticeDeletionTags tags;
    private final PracticeRepository practices;
    private final DraftErasure erasure;
    private final PracticeDeletion deletion;
    private final WorkspaceQueries workspaces;
    private final AuditLog audit;
    private final JsonMapper mapper;

    @Transactional
    public void deleteDraft(WorkspaceContext ctx, String slug, @Nullable EntityTagPrecondition expected) {
        lock(ctx);
        var practice = practices
                .findWithDraftsByWorkspaceIdAndSlug(ctx.id(), slug)
                .orElseThrow(() -> new EntityNotFoundException("Practice", slug));
        tags.checkPractice(ctx.id(), practice, expected);
        PracticeService.requireDraft(practice);
        erasure.deleteAll(ctx.id(), practice.getId());
        audit.record(ConfigAuditEntry.deleted(
                ConfigAuditEntityType.PRACTICE_DEFINITION,
                practice.getId(),
                ctx.id(),
                PracticeDefinitionSnapshot.of(practice, mapper)));
        practices.delete(practice);
        practices.flush();
    }

    @Transactional
    public void deletePractice(WorkspaceContext ctx, String slug, @Nullable EntityTagPrecondition expected) {
        lock(ctx);
        Practice practice = practices
                .findByWorkspaceIdAndSlug(ctx.id(), slug)
                .orElseThrow(() -> new EntityNotFoundException("Practice", slug));
        tags.checkPractice(ctx.id(), practice, expected);
        deletion.beforePracticeDeletion(ctx.id(), practice.getId());
        audit.record(ConfigAuditEntry.deleted(
                ConfigAuditEntityType.PRACTICE_DEFINITION,
                practice.getId(),
                ctx.id(),
                PracticeDefinitionSnapshot.of(practice, mapper)));
        try {
            practices.delete(practice);
            practices.flush();
        } catch (DataIntegrityViolationException exception) {
            throw ProblemType.PRACTICE_HAS_REVIEW_HISTORY.conflict(
                    "This practice has recorded review history and cannot be deleted. Use Stop instead.", exception);
        }
    }

    private void lock(WorkspaceContext ctx) {
        if (workspaces.findByIdForUpdate(ctx.id()).isEmpty())
            throw new EntityNotFoundException("Workspace", ctx.slug());
    }
}
