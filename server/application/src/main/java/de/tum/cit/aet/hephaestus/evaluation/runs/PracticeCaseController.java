package de.tum.cit.aet.hephaestus.evaluation.runs;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.signin.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.CaseNoteDTO;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.SaveCaseRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.reviews.review.SavedCaseDTO;
import de.tum.cit.aet.hephaestus.reviews.review.SavedCases;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practice-trials/cases")
@Tag(name = "Practice reviews")
@RequiredArgsConstructor
@RequireAtLeastWorkspaceAdmin
public class PracticeCaseController {
    private final PracticeTrialService trials;
    private final SavedCases cases;

    @PostMapping
    @RateLimited(RateLimit.START_WORK)
    @AuditExempt(reason = "A private case changes no workspace settings")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "savePracticeCase", summary = "Save work for a test without running the check")
    public SavedCaseDTO save(WorkspaceContext workspace, @Valid @RequestBody SaveCaseRequestDTO body) {
        return trials.saveCase(workspace.id(), body);
    }

    @GetMapping
    @RateLimited(RateLimit.PROVIDER_CALL)
    @Operation(operationId = "listPracticeCases", summary = "List your saved cases")
    public CursorPageDTO<SavedCaseDTO> list(
            WorkspaceContext workspace,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        return cases.list(PersonAct.fromPrincipal(), workspace.id(), cursor, size);
    }

    @PutMapping("/{caseRef}/note")
    @RateLimited(RateLimit.START_WORK)
    @AuditExempt(reason = "The note is private to the admin who saved the case")
    @Operation(operationId = "editPracticeCaseNote", summary = "Change your note on a saved case")
    public SavedCaseDTO editNote(
            WorkspaceContext workspace, @PathVariable UUID caseRef, @Valid @RequestBody CaseNoteDTO body) {
        return cases.editNote(PersonAct.fromPrincipal(), workspace.id(), caseRef, body.note());
    }

    @DeleteMapping("/{caseRef}")
    @RecentSignInExempt(reason = "deletes the admin's own saved work for tests; changes no access")
    @AuditExempt(reason = "Only the requester can delete a private case")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "deletePracticeCase", summary = "Delete the saved work and its note")
    public void delete(WorkspaceContext workspace, @PathVariable UUID caseRef) {
        cases.delete(PersonAct.fromPrincipal(), workspace.id(), caseRef);
    }
}
