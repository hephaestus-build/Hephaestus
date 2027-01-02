package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.collection;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * The collections that one Outline connection reads. An admin sees the name and the ID of a collection here, and never
 * how much work is in it. Faults of Outline are answered by {@link OutlineCollectionControllerAdvice}.
 */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/connections/{connectionId}/collections")
@RequireAtLeastWorkspaceAdmin
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
@Validated
@Tag(name = "Outline collections", description = "The collections that an Outline connection reads")
@ApiResponse(
        responseCode = "403",
        description = "The account is not an admin of this workspace",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
@ApiResponse(
        responseCode = "404",
        description = "The workspace has no Outline connection with this ID, or it does not include this collection",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
public class ConnectionCollectionController {
    private static final String INGESTION =
            "which collections are read is ingestion scope, not a control that gates delivery; not recorded";

    private final ConnectionCollectionService collections;

    @GetMapping
    @Operation(operationId = "listConnectionCollections", summary = "List the collections of an Outline connection")
    @ApiResponse(responseCode = "200", description = "Each included collection, also a paused one")
    public ConnectionCollectionListDTO listConnectionCollections(
            WorkspaceContext workspace, @PathVariable long connectionId) {
        return collections.list(workspace.id(), connectionId);
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping("/available")
    @Operation(
            operationId = "listAvailableConnectionCollections",
            summary = "Ask Outline which collections the connection can read and does not include")
    @ApiResponse(responseCode = "200", description = "The collections. The answer is not cached")
    @ApiResponse(
            responseCode = "400",
            description = "The search is too long",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The connection is not active",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "502",
            description = "Outline gave no usable answer",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "Outline limits requests. Retry-After says how many seconds to wait",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<AvailableCollectionsDTO> listAvailableConnectionCollections(
            WorkspaceContext workspace,
            @PathVariable long connectionId,
            @RequestParam(required = false) @Size(max = 200) @Nullable String q) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(collections.available(workspace.id(), connectionId, q));
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @PostMapping
    @Operation(
            operationId = "includeConnectionCollections",
            summary = "Include collections in what an Outline connection reads")
    @ApiResponse(responseCode = "200", description = "Each collection of the request, included or refused")
    @ApiResponse(
            responseCode = "400",
            description = "The request names no collection, too many, or one without an ID",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The connection is not active",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "502",
            description = "Outline gave no usable answer",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "Outline limits requests. Retry-After says how many seconds to wait",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @AuditExempt(reason = INGESTION)
    public IncludedCollectionsDTO includeConnectionCollections(
            WorkspaceContext workspace,
            @PathVariable long connectionId,
            @Valid @RequestBody IncludeCollectionsRequestDTO request) {
        return collections.include(workspace.id(), connectionId, request.collections());
    }

    @GetMapping("/{nativeId}")
    @Operation(
            operationId = "getConnectionCollection",
            summary = "Read one collection of an Outline connection, and what its end removes")
    @ApiResponse(responseCode = "200", description = "The collection")
    public ConnectionCollectionDetailDTO getConnectionCollection(
            WorkspaceContext workspace, @PathVariable long connectionId, @PathVariable String nativeId) {
        return collections.one(workspace.id(), connectionId, nativeId);
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @PatchMapping("/{nativeId}")
    @Operation(operationId = "updateConnectionCollection", summary = "Pause or resume a collection. Its documents stay")
    @ApiResponse(responseCode = "200", description = "The collection after the change")
    @ApiResponse(
            responseCode = "400",
            description = "The choice is absent",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The connection is not active",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "422",
            description = "The collection was deleted in Outline",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @AuditExempt(reason = INGESTION)
    public ConnectionCollectionDTO updateConnectionCollection(
            WorkspaceContext workspace,
            @PathVariable long connectionId,
            @PathVariable String nativeId,
            @Valid @RequestBody UpdateConnectionCollectionRequestDTO request) {
        return collections.pause(workspace.id(), connectionId, nativeId, request.paused());
    }

    @RecentSignInExempt(reason = "a workspace admin can include the collection again, and the next sync restores it")
    @DeleteMapping("/{nativeId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "endConnectionCollection",
            summary = "End a collection and erase its documents in Hephaestus")
    @ApiResponse(responseCode = "204", description = "The connection does not include the collection anymore")
    @ApiResponse(
            responseCode = "400",
            description = "The version is absent",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The connection is not active, or the collection was included again since",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @AuditExempt(reason = INGESTION)
    public void endConnectionCollection(
            WorkspaceContext workspace,
            @PathVariable long connectionId,
            @PathVariable String nativeId,
            @RequestParam @NotBlank @Size(max = 64) String version) {
        collections.end(workspace.id(), connectionId, nativeId, version);
    }
}
