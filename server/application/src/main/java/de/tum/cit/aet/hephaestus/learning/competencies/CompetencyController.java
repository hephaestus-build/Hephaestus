package de.tum.cit.aet.hephaestus.learning.competencies;

import de.tum.cit.aet.hephaestus.accounts.audited.AuditExempt;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.learning.competencies.dto.UpdateCompetencyLookRequestDTO;
import de.tum.cit.aet.hephaestus.learning.material.LearningReads;
import de.tum.cit.aet.hephaestus.learning.material.dto.ChangeKeysRequestDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.CompetencyDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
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

/** The competencies of a workspace: every member reads them, and an admin arranges them. */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/learning")
@RequiredArgsConstructor
@ConditionalOnServerRole
public class CompetencyController {
    private final CompetencyService competencies;
    private final LearningReads reads;

    @GetMapping("/competencies")
    @PreAuthorize("@workspaceSecure.isMember()")
    @Operation(
            operationId = "listCompetencies",
            summary = "List the competencies in use with their material, in the order of the workspace")
    public List<CompetencyDTO> list(WorkspaceContext ctx) {
        return reads.competencies(ctx);
    }

    @PutMapping("/competencies/order")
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

    @PutMapping("/entries/{key}/material")
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_ENTRY")
    @Operation(operationId = "setCompetencyMaterial", summary = "Say what explains a competency, in its order")
    @ApiResponse(responseCode = "204", description = "The competency has this material")
    @ApiResponse(
            responseCode = "409",
            description = "from is not true any more",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> material(
            WorkspaceContext ctx, @PathVariable String key, @RequestBody @Valid ChangeKeysRequestDTO request) {
        competencies.setMaterial(ctx, key, request.from(), request.to());
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/entries/{key}")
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
