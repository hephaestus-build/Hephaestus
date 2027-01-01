package de.tum.cit.aet.hephaestus.work.integrations.figma;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditExempt;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.integrations.figma.FigmaApi;
import de.tum.cit.aet.hephaestus.connections.integrations.figma.FigmaCatalog;
import de.tum.cit.aet.hephaestus.connections.integrations.figma.FigmaScopes;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemImports;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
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

    private final ItemImports imports;
    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;

    public record FigmaCheckDTO(@NonNull String name, int files) {}

    public record FigmaSelectionDTO(
            @NonNull UUID id, @NonNull String scope, boolean workspaceVisible) {}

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
    @Transactional(readOnly = true)
    public List<FigmaSelectionDTO> list(WorkspaceContext workspace, @PathVariable long connectionId) {
        return jdbc.sql(
                        "SELECT id,scope,workspace_visible FROM figma.selection WHERE workspace_id=? AND connection_id=? ORDER BY scope")
                .params(workspace.id(), connectionId)
                .query((row, index) ->
                        new FigmaSelectionDTO(row.getObject(1, UUID.class), row.getString(2), row.getBoolean(3)))
                .list();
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
        var version = Objects.requireNonNull(transactions.execute(status -> jdbc.sql(
                        "SELECT lifecycle_generation,credentials_generation FROM connection WHERE workspace_id=? AND id=? AND kind='FIGMA' AND state='ACTIVE'")
                .params(workspace.id(), connectionId)
                .query((row, index) -> new ConnectionVersion(row.getLong(1), row.getLong(2)))
                .optional()
                .orElseThrow(() -> new EntityNotFoundException("Figma connection", connectionId))));
        var selection = new FigmaSelectionDTO(UUID.randomUUID(), request.scope(), request.workspaceVisible());
        var page = client.send(
                FigmaApi.LIST,
                new SyncRun.FullPageRequest(
                        FigmaSync.KIND,
                        new SyncRun.ListKey(selection.id().toString(), request.scope()),
                        Optional.empty()));
        if (page.content().isEmpty())
            throw new InvalidInputException(
                    "Choose a file or a folder with files that Figma lets this connection read.");
        var source = new WorkspaceConnectionRef(
                IntegrationKind.FIGMA, workspace.id(), client.principal().team(), connectionId);
        transactions.executeWithoutResult(status -> {
            int inserted = jdbc.sql("""
                    INSERT INTO figma.selection(workspace_id,connection_id,id,scope,workspace_visible)
                    VALUES (?,?,?,?,?) ON CONFLICT DO NOTHING
                    """)
                    .params(workspace.id(), connectionId, selection.id(), request.scope(), selection.workspaceVisible())
                    .update();
            if (inserted == 0) throw new InvalidInputException("This selection is already included.");
            for (var file : page.content()) sync.save(version, source, selection.id(), file);
        });
        events.publishEvent(new FigmaScopes.Changed(client.receiver()));
        return selection;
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
        transactions.executeWithoutResult(status -> {
            var owner = jdbc.sql("SELECT id FROM connection WHERE workspace_id=? AND id=? AND kind='FIGMA' FOR UPDATE")
                    .params(workspace.id(), connectionId)
                    .query(Long.class)
                    .optional();
            if (owner.isEmpty()) throw new EntityNotFoundException("Figma connection", connectionId);
            var source = new WorkspaceConnectionRef(IntegrationKind.FIGMA, workspace.id(), null, connectionId);
            var items = jdbc.sql(
                            "SELECT item_id FROM figma.file WHERE workspace_id=? AND connection_id=? AND selection_id=? ORDER BY item_id")
                    .params(workspace.id(), connectionId, selection)
                    .query(Long.class)
                    .list();
            items.forEach(item -> imports.withdraw(source, item));
            jdbc.sql("DELETE FROM figma.selection WHERE workspace_id=? AND connection_id=? AND id=?")
                    .params(workspace.id(), connectionId, selection)
                    .update();
        });
        events.publishEvent(new FigmaScopes.Changed(new Receiver(workspace.id(), connectionId)));
    }
}
