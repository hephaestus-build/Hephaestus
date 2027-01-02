package de.tum.cit.aet.hephaestus.learning.outcomes;

import de.tum.cit.aet.hephaestus.learning.LearningKind;
import de.tum.cit.aet.hephaestus.learning.entry.LearningReads;
import de.tum.cit.aet.hephaestus.learning.entry.dto.ChangeKeysRequestDTO;
import de.tum.cit.aet.hephaestus.learning.outcomes.dto.LearningOutcomeDTO;
import de.tum.cit.aet.hephaestus.learning.outcomes.dto.UpdateCompetencyLookRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

/** The outcomes of a workspace: every member reads them, and an admin arranges the competencies. */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/learning")
@RequiredArgsConstructor
@ConditionalOnServerRole
public class LearningOutcomeController {
    private final CompetencyService competencies;
    private final LearningReads reads;

    @GetMapping("/outcomes")
    @PreAuthorize("@workspaceSecure.isMember()")
    @Operation(
            operationId = "listLearningOutcomes",
            summary =
                    "List the outcomes in use: the competencies in the order of the workspace, then the learning outcomes")
    public List<LearningOutcomeDTO> list(WorkspaceContext ctx) {
        return reads.inUse(ctx, LearningKind.OUTCOME, null).stream()
                .map(LearningOutcomeDTO::of)
                .toList();
    }

    @PutMapping("/outcomes/order")
    @RequireAtLeastWorkspaceAdmin
    @AuditExempt(reason = "Order changes presentation only")
    @Operation(operationId = "setCompetencyOrder", summary = "Put the competencies in a new order")
    @ApiResponse(responseCode = "204", description = "The competencies have this order")
    @ApiResponse(
            responseCode = "409",
            description = "from is not true any more",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> order(WorkspaceContext ctx, @RequestBody @Valid ChangeKeysRequestDTO request) {
        competencies.setOrder(ctx, request.from(), request.to());
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/outcomes/{key}")
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_ENTRY")
    @Operation(operationId = "updateCompetencyLook", summary = "Change the icon and the color of a competency")
    @ApiResponse(responseCode = "204", description = "The competency has this look")
    public ResponseEntity<Void> look(
            WorkspaceContext ctx,
            @PathVariable String key,
            @RequestBody @Valid UpdateCompetencyLookRequestDTO request) {
        competencies.setLook(ctx, key, request.icon(), request.color());
        return ResponseEntity.noContent().build();
    }
}
