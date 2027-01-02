package de.tum.cit.aet.hephaestus.learning.entry.catalog;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.CatalogItemDTO;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.LearningReleaseDTO;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.LearningReleaseDecisionDTO;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.OfferedLearningDTO;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.TakeOfferedLearningRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

/** How a workspace admin takes entries of the catalog and decides about newer texts. */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/learning")
@RequiredArgsConstructor
@RequireAtLeastWorkspaceAdmin
@ConditionalOnServerRole
public class LearningAdoptionController {
    private static final String CHANGED = "One of the two texts changed after the admin compared them";

    private final LearningAdoptionService adoption;

    @GetMapping("/catalog")
    @Operation(operationId = "listOfferedLearning", summary = "List what the catalog of the instance offers")
    public List<CatalogItemDTO> offered(WorkspaceContext ctx) {
        return adoption.offered(ctx);
    }

    @GetMapping("/catalog/{key}")
    @Operation(
            operationId = "getOfferedLearning",
            summary = "Read the text of a catalog entry before you take it",
            description = "People read an entry as soon as the workspace takes it.")
    public OfferedLearningDTO offeredEntry(WorkspaceContext ctx, @PathVariable String key) {
        return adoption.offered(ctx, key);
    }

    @PostMapping("/catalog/{key}")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_ENTRY")
    @Operation(
            operationId = "takeFromLearningCatalog",
            summary = "Take an entry of the catalog",
            description =
                    "It brings everything that helps with it and that the workspace does not have yet, step by step.")
    @ApiResponse(responseCode = "204", description = "The workspace has the entry")
    @ApiResponse(
            responseCode = "409",
            description = "The workspace has an entry of its own with this key, or the catalog has another text now",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> take(
            WorkspaceContext ctx, @PathVariable String key, @RequestBody @Valid TakeOfferedLearningRequestDTO request) {
        adoption.take(ctx, key, request.offeredTag());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/releases")
    @RateLimited(RateLimit.WORK_READ)
    @Operation(
            operationId = "listLearningReleases",
            summary = "List the newer texts of the catalog that wait for a decision")
    public List<LearningReleaseDTO> releases(WorkspaceContext ctx) {
        return adoption.releases(ctx);
    }

    @PostMapping("/releases/{key}/take")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_ENTRY")
    @Operation(
            operationId = "takeLearningRelease",
            summary = "Put the text of the catalog in use",
            description = "The earlier text stays as a version. A draft stays as it is.")
    @ApiResponse(responseCode = "204", description = "People read the text of the catalog")
    @ApiResponse(
            responseCode = "409",
            description = CHANGED,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> takeRelease(
            WorkspaceContext ctx, @PathVariable String key, @RequestBody @Valid LearningReleaseDecisionDTO decision) {
        adoption.takeRelease(ctx, key, decision);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/releases/{key}/keep-own")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_ENTRY")
    @Operation(
            operationId = "keepOwnLearningText",
            summary = "Keep the text in use although the catalog has a newer one")
    @ApiResponse(responseCode = "204", description = "The text in use stays")
    @ApiResponse(
            responseCode = "409",
            description = CHANGED,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> keepOwn(
            WorkspaceContext ctx, @PathVariable String key, @RequestBody @Valid LearningReleaseDecisionDTO decision) {
        adoption.keepOwn(ctx, key, decision);
        return ResponseEntity.noContent().build();
    }
}
