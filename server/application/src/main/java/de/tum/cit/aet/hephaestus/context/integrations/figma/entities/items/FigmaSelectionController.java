package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.signin.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaCatalog;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaScopes;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaSelectionRepository.Selection;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;

@WorkspaceScopedController
@TeamOnly
@RequestMapping("/connections/{connectionId}/figma")
@RequireAtLeastWorkspaceAdmin
@ConditionalOnServerRole
@RequiredArgsConstructor
@Validated
@ApiResponse(
        responseCode = "403",
        description = "The account cannot manage this connection or the grant changed",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
@ApiResponse(
        responseCode = "404",
        description = "The connection is unavailable",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
public class FigmaSelectionController {
    private static final String SCOPE = "(file|folder):[A-Za-z0-9_-]{1,128}";
    private static final String INGESTION =
            "The selection controls which files to read. It does not enable posting feedback.";
    private final ConnectionClients clients;
    private final FigmaSync sync;
    private final ApplicationEventPublisher events;

    private ConnectionClient client(WorkspaceContext workspace, long connectionId) {
        var client = clients.open(new Receiver(workspace.id(), connectionId));
        if (!client.principal().integration().equals("figma"))
            throw new EntityNotFoundException("Figma connection", connectionId);
        return client;
    }

    public record FigmaCheckDTO(@NonNull String name, int files) {}

    public record FigmaSelectionDTO(
            @NonNull UUID id,
            @NonNull String scope,
            boolean workspaceVisible,
            @NonNull String name,
            int files) {
        private static FigmaSelectionDTO from(Selection selection, int files) {
            return new FigmaSelectionDTO(
                    selection.id(), selection.scope(), selection.workspaceVisible(), selection.name(), files);
        }
    }

    public record SelectFigmaFilesDTO(
            @NotBlank @Pattern(regexp = SCOPE) String scope,
            @NotNull Boolean workspaceVisible) {}

    @GetMapping("/check")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @ApiResponse(responseCode = "200", description = "The selection name and file count", useReturnTypeSchema = true)
    @ApiResponse(
            responseCode = "400",
            description = "The file or folder identifier is invalid",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "422",
            description = "The selection is too large or Figma did not allow access",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Operation(operationId = "checkFigmaSelection", summary = "Check which files Figma lets the connection read")
    public ResponseEntity<FigmaCheckDTO> check(
            WorkspaceContext workspace,
            @PathVariable long connectionId,
            @RequestParam @Pattern(regexp = SCOPE) String scope) {
        var client = client(workspace, connectionId);
        var result = FigmaCatalog.select(
                scope, key -> client.send(FigmaApi.META, key), key -> client.send(FigmaApi.FILES, key));
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new FigmaCheckDTO(result.name(), result.keys().size()));
    }

    @GetMapping("/selections")
    @ApiResponse(responseCode = "200", description = "The included files and folders", useReturnTypeSchema = true)
    @Operation(operationId = "listFigmaSelections", summary = "List the files and folders included from Figma")
    public List<FigmaSelectionDTO> list(WorkspaceContext workspace, @PathVariable long connectionId) {
        return sync.list(workspace.id(), connectionId).stream()
                .map(row -> FigmaSelectionDTO.from(row.selection(), row.files()))
                .toList();
    }

    @PostMapping("/selections")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @AuditExempt(reason = INGESTION)
    @ApiResponse(responseCode = "200", description = "The new selection", useReturnTypeSchema = true)
    @ApiResponse(
            responseCode = "400",
            description = "The selection is invalid or already included",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "422",
            description = "The selection is too large or Figma did not allow access",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Operation(operationId = "selectFigmaFiles", summary = "Include a Figma file or the files directly in a folder")
    public FigmaSelectionDTO select(
            WorkspaceContext workspace,
            @PathVariable long connectionId,
            @Valid @RequestBody SelectFigmaFilesDTO request) {
        // Opening the client can renew an expired grant. Save only against the generation used for the read.
        var client = client(workspace, connectionId);
        var version = sync.version(workspace.id(), connectionId);
        var id = UUID.randomUUID();
        var page = client.send(
                FigmaApi.LIST,
                new SyncRun.FullPageRequest(
                        FigmaSync.KIND, new SyncRun.ListKey(id.toString(), request.scope()), Optional.empty()));
        var files = page.content().files();
        if (files.isEmpty())
            throw new InvalidInputException(
                    "Choose a file or a folder with files that Figma lets this connection read.");
        var selection = new Selection(
                id,
                request.scope(),
                request.workspaceVisible(),
                page.content().name().orElseThrow());
        var source = new WorkspaceConnectionRef(
                IntegrationKind.FIGMA, workspace.id(), client.principal().team(), connectionId);
        sync.include(version, source, selection, files);
        events.publishEvent(new FigmaScopes.Changed(client.receiver()));
        return FigmaSelectionDTO.from(selection, files.size());
    }

    @DeleteMapping("/selections/{selection}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RecentSignInExempt(reason = "A workspace admin can include the files again.")
    @AuditExempt(reason = INGESTION)
    @ApiResponse(responseCode = "204", description = "The selection was removed", content = @Content)
    @Operation(
            operationId = "removeFigmaSelection",
            summary = "Stop reading a file or folder and remove its files from Work")
    public void remove(WorkspaceContext workspace, @PathVariable long connectionId, @PathVariable UUID selection) {
        sync.remove(workspace.id(), connectionId, selection);
        events.publishEvent(new FigmaScopes.Changed(new Receiver(workspace.id(), connectionId)));
    }
}
