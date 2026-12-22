package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.TransitionRequest;
import de.tum.cit.aet.hephaestus.connections.oauth.OAuthBrowserBinding;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectInitiation;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * Administrative REST surface for managing per-workspace
 * {@link de.tum.cit.aet.hephaestus.connections.connection.Connection} rows — list, read,
 * connect and disconnect.
 *
 * <p>Thin HTTP adapter: all repository access lives in {@link ConnectionAdminService};
 * the state machine + audit invariants live in {@link ConnectionLifecycle}; per-kind
 * vendor flows live in {@link ConnectionStrategy} implementations. The controller's
 * only jobs are HTTP wire mapping (DTO ↔ entity), strategy resolution, and exception
 * translation.
 *
 * <p>{@link WorkspaceScopedController} prefixes every route with
 * {@code /workspaces/{workspaceSlug}} (the repo-wide convention) so the
 * {@code WorkspaceContextFilter} resolves the tenant + the caller's roles before
 * {@link RequireAtLeastWorkspaceAdmin} runs. The resolved {@link WorkspaceContext} supplies
 * the numeric workspace id to the service layer.
 */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/connections")
@RequireAtLeastWorkspaceAdmin
@Tag(name = "Connections", description = "Workspace integration connection management")
@ApiResponse(
        responseCode = "403",
        description = "The account is not an admin of this workspace",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
public class ConnectionController {

    private static final Logger log = LoggerFactory.getLogger(ConnectionController.class);

    private static final String NEXT_ACTION_EXAMPLE = "{\"nextAction\":{\"type\":\"REDIRECT\","
            + "\"url\":\"https://provider.example.com/authorize?state=example-state\","
            + "\"expiresAt\":\"2026-12-01T09:10:00Z\"}}";

    private final ConnectionAdminService admin;
    private final ConnectionLifecycle connectionLifecycle;
    private final ConnectionStrategies strategies;
    private final OAuthBrowserBinding browserBinding;
    private final PublicApiUrls publicApiUrls;

    public ConnectionController(
            ConnectionAdminService admin,
            ConnectionLifecycle connectionLifecycle,
            ConnectionStrategies strategies,
            OAuthBrowserBinding browserBinding,
            PublicApiUrls publicApiUrls) {
        this.admin = admin;
        this.browserBinding = browserBinding;
        this.publicApiUrls = publicApiUrls;
        this.connectionLifecycle = connectionLifecycle;
        this.strategies = strategies;
    }

    @GetMapping
    @ApiResponse(responseCode = "200", description = "Each connection of the workspace")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace does not exist, or the account cannot open it",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<List<ConnectionSummaryDTO>> list(WorkspaceContext workspace) {
        return ResponseEntity.ok(admin.listForWorkspace(workspace.id()));
    }

    @GetMapping("/catalog")
    @Operation(summary = "Every integration kind this workspace could connect, joined against existing connections")
    @ApiResponse(responseCode = "200", description = "Each integration, with the connection that the workspace has")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace does not exist, or the account cannot open it",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<List<IntegrationCatalogEntryDTO>> getIntegrationCatalog(WorkspaceContext workspace) {
        return ResponseEntity.ok(admin.catalog(workspace.id(), strategies.connectable()));
    }

    @GetMapping("/{id}")
    @ApiResponse(responseCode = "200", description = "The connection")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no connection with this ID",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<ConnectionDetailDTO> read(WorkspaceContext workspace, @PathVariable Long id) {
        Connection connection = admin.findInWorkspaceOrThrow(workspace.id(), id);
        return ResponseEntity.ok(ConnectionDetailDTO.from(connection));
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @PostMapping
    @Operation(
            summary = "Connect or reconnect an integration",
            description =
                    "A kind that takes a token answers with its active connection. For a kind that an admin approves at "
                            + "the provider, the answer has a next action. Open its page, then read the connections again.")
    @ApiResponse(
            responseCode = "201",
            description = "The connection is new and active. The answer has `connection`.",
            headers =
                    @Header(
                            name = HttpHeaders.LOCATION,
                            description = "The address of the connection",
                            required = true,
                            schema = @Schema(type = "string", format = "uri")),
            content = @Content(schema = @Schema(implementation = CreateConnectionResultDTO.class)))
    @ApiResponse(
            responseCode = "200",
            description =
                    "An earlier connection is active again, or an admin must first approve at the provider. The answer has "
                            + "`connection` or `nextAction`.",
            content =
                    @Content(
                            schema = @Schema(implementation = CreateConnectionResultDTO.class),
                            examples = @ExampleObject(name = "approveAtProvider", value = NEXT_ACTION_EXAMPLE)))
    @ApiResponse(
            responseCode = "400",
            description =
                    "The integration cannot connect this way, or the workspace is not ready for it. The answer says what to do.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The workspace does not exist, or the account cannot open it",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description =
                    "An earlier connection to the same place is not cleaned up yet, or the workspace already has an Outline connection",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "422",
            description = "The provider refused the token, or the token does not reach the work of this workspace",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "502",
            description = "The provider gave no answer that confirms or refuses the token",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONNECTION_AUDIT)
    public ResponseEntity<CreateConnectionResultDTO> createConnection(
            WorkspaceContext workspace,
            @Valid @RequestBody CreateConnectionRequest body,
            HttpServletResponse response) {
        ConnectionStrategy strategy = strategies.forKind(body.integration());
        if (strategy == null) {
            throw new InvalidInputException("This instance cannot connect that integration.");
        }

        long accountId = CurrentAccount.requireId();
        ConnectInitiation initiation = strategy.initiate(new ConnectionStrategy.InitiateRequest(
                workspace.id(), body.integration(), body.serverUrl(), body.token(), accountId));

        return switch (initiation) {
            case ConnectInitiation.RedirectToVendor redirect -> {
                browserBinding.bind(response, redirect.state().value());
                yield ResponseEntity.ok(
                        new CreateConnectionResultDTO(null, ConnectionNextActionDTO.redirect(redirect)));
            }
            case ConnectInitiation.Inline inline -> {
                var result = admin.createInlineConnection(workspace.id(), body.integration(), inline, accountId);
                var connected = new CreateConnectionResultDTO(ConnectionSummaryDTO.from(result.connection()), null);
                yield result.created()
                        ? ResponseEntity.created(publicApiUrls.uri(
                                        "/workspaces/{workspaceSlug}/connections/{id}",
                                        workspace.slug(),
                                        result.connection().getId()))
                                .body(connected)
                        : ResponseEntity.ok(connected);
            }
        };
    }

    /** The row stays, as UNINSTALLED: the provider cleanup and a later reconnect need it. */
    @DeleteMapping("/{id}")
    @Operation(
            operationId = "disconnectConnection",
            summary = "Disconnect an integration",
            description =
                    "Erases the work that Hephaestus copied from the integration. If the erasure fails, the connection "
                            + "does not change. Hephaestus then asks the provider to remove what it installed there, and tries again "
                            + "later if the provider does not confirm. A later read shows the connection in the state `UNINSTALLED`.")
    @ApiResponse(responseCode = "204", description = "The integration is disconnected")
    @ApiResponse(
            responseCode = "400",
            description = "If-Match is not an entity tag",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no connection with this ID",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "A sync is running and was asked to stop, or the integration is off on this server",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "412",
            description = "The state of the connection changed after it was read",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "428",
            description = "If-Match is required",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "500",
            description = "The copied work could not be erased. The connection did not change.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONNECTION_AUDIT)
    @RecentSignInExempt(
            reason =
                    "grants no access, but erases for good: the synced work, and for Slack the messages and the channel"
                            + " consent")
    public ResponseEntity<Void> disconnectConnection(
            WorkspaceContext workspace,
            @PathVariable Long id,
            @Parameter(description = "The `etag` of the connection that the admin disconnects", required = true)
                    @RequestHeader(name = HttpHeaders.IF_MATCH, required = false)
                    @Nullable
                    String ifMatch) {
        Connection connection = admin.findInWorkspaceOrThrow(workspace.id(), id);
        EntityTagPrecondition precondition = ifMatch == null ? null : EntityTagPrecondition.parse(ifMatch);
        connectionLifecycle.disconnect(
                connection,
                TransitionRequest.byAccount(
                        IntegrationState.UNINSTALLED,
                        "DISCONNECT",
                        "ADMIN",
                        CurrentAccount.requireId(),
                        "disconnect-" + connection.getId() + "-" + UUID.randomUUID(),
                        null),
                strategies.forKind(connection.getKind()),
                locked -> EntityTagPrecondition.requireExact(
                        precondition, Long.toString(locked.getLifecycleGeneration())));
        return ResponseEntity.noContent().build();
    }

    /**
     * Not-found is signalled as {@link NoSuchElementException} by {@code ConnectionAdminService}
     * (deliberately undistinguished from cross-workspace reads to avoid leaking workspace
     * boundaries). It is mapped locally — rather than globally — so a stray {@code Optional.get()}
     * elsewhere in the app still surfaces as a 500, not a misleading 404.
     * {@code EntityNotFoundException}, {@code InvalidInputException} and {@code DataIntegrityViolationException}
     * are handled by {@code GlobalControllerAdvice}; a generic {@code IllegalArgumentException} or
     * {@code IllegalStateException} gets fixed text there or in {@code WorkspaceControllerAdvice}.
     */
    @ExceptionHandler(NoSuchElementException.class)
    ProblemDetail handleNotFound(NoSuchElementException e) {
        // An empty Optional throws this type with a message for developers, so the response carries fixed text.
        log.info("Connection lookup 404: {}", e.getClass().getSimpleName());
        ProblemDetail problem =
                ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "We could not find this connection.");
        problem.setTitle("Resource not found");
        return problem;
    }

    @ExceptionHandler(ConnectionBusyException.class)
    ProblemDetail handleBusyConnection(ConnectionBusyException e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
        problem.setTitle("Connection has an active sync job");
        problem.setProperty("connectionId", e.connectionId());
        problem.setProperty("jobId", e.jobId());
        return problem;
    }
}
