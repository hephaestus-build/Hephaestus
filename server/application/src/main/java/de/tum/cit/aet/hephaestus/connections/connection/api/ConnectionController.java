package de.tum.cit.aet.hephaestus.connections.connection.api;

import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionBusyException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService.TransitionRequest;
import de.tum.cit.aet.hephaestus.connections.oauth.OAuthBrowserBinding;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionStrategy.ConnectInitiation;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAvailability;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import tools.jackson.databind.ObjectMapper;

/**
 * Administrative REST surface for managing per-workspace
 * {@link de.tum.cit.aet.hephaestus.connections.connection.Connection} rows — list, read,
 * initiate, status transitions (suspend / reactivate / disconnect via {@code PATCH /status}), audit.
 *
 * <p>Thin HTTP adapter: all repository access lives in {@link ConnectionAdminService};
 * the state machine + audit invariants live in {@link ConnectionService}; per-kind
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
public class ConnectionController {

    private static final Logger log = LoggerFactory.getLogger(ConnectionController.class);

    private final ConnectionAdminService admin;
    private final ConnectionService connectionService;
    private final ObjectMapper objectMapper;
    private final Map<IntegrationKind, ConnectionStrategy> strategies;
    private final OAuthBrowserBinding browserBinding;
    private final Set<IntegrationKind> connectable;

    public ConnectionController(
            ConnectionAdminService admin,
            ConnectionService connectionService,
            ObjectMapper objectMapper,
            List<ConnectionStrategy> strategyBeans,
            List<WorkspaceProviderAvailability> providers,
            OAuthBrowserBinding browserBinding) {
        this.admin = admin;
        this.browserBinding = browserBinding;
        this.connectionService = connectionService;
        this.objectMapper = objectMapper;
        this.strategies = strategyBeans.stream()
                .collect(Collectors.toUnmodifiableMap(ConnectionStrategy::kind, s -> s, (a, b) -> {
                    throw new IllegalStateException("Duplicate ConnectionStrategy for kind=" + a.kind()
                            + ": "
                            + a.getClass()
                            + " vs "
                            + b.getClass());
                }));
        // A disabled source still needs its lifecycle strategy to erase a previous installation.
        var enabledSources = providers.stream()
                .filter(provider -> provider.hintUrl().isPresent())
                .map(WorkspaceProviderAvailability::kind)
                .collect(Collectors.toSet());
        this.connectable = strategies.keySet().stream()
                .filter(kind -> kind.family() != IntegrationFamily.SCM || enabledSources.contains(kind))
                .collect(Collectors.toUnmodifiableSet());
    }

    @GetMapping
    public ResponseEntity<List<ConnectionSummaryDTO>> list(WorkspaceContext workspace) {
        List<ConnectionSummaryDTO> summaries = admin.listForWorkspace(workspace.id()).stream()
                .map(c -> ConnectionSummaryDTO.from(c))
                .toList();
        return ResponseEntity.ok(summaries);
    }

    @GetMapping("/catalog")
    @Operation(summary = "Every integration kind this workspace could connect, joined against existing connections")
    public ResponseEntity<List<IntegrationCatalogEntryDTO>> getIntegrationCatalog(WorkspaceContext workspace) {
        return ResponseEntity.ok(admin.catalog(workspace.id(), connectable));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ConnectionDetailDTO> read(WorkspaceContext workspace, @PathVariable Long id) {
        Connection connection = admin.findInWorkspaceOrThrow(workspace.id(), id);
        return ResponseEntity.ok(ConnectionDetailDTO.from(connection, objectMapper));
    }

    @PostMapping
    @Audited(ledger = AuditLedger.CONNECTION_AUDIT)
    public ResponseEntity<InitiateConnectionResponseDTO> initiate(
            WorkspaceContext workspace,
            @Valid @RequestBody @NotNull InitiateConnectionRequestDTO body,
            @Nullable Authentication authentication,
            HttpServletResponse response) {
        Long workspaceId = workspace.id();
        if (body == null || body.kind() == null) {
            throw new InvalidInputException("Choose an integration to connect.");
        }

        ConnectionStrategy strategy = strategies.get(body.kind());
        if (strategy == null) {
            throw new InvalidInputException("This instance cannot connect that integration.");
        }

        // A strategy refuses its input (e.g. a missing 'pat' for GitLab) with InvalidInputException, which
        // GlobalControllerAdvice returns as a 400 with the strategy's sentence.
        Map<String, String> userInput = body.userInput() == null ? Map.of() : body.userInput();
        ConnectInitiation initiation = strategy.initiate(new ConnectionStrategy.InitiateRequest(
                workspaceId, body.kind(), userInput, CurrentAccount.requireId()));

        return switch (initiation) {
            case ConnectInitiation.RedirectToVendor r -> {
                browserBinding.bind(response, r.oauthState());
                yield ResponseEntity.ok(InitiateConnectionResponseDTO.redirect(r.vendorUrl()));
            }
            case ConnectInitiation.Inline inline -> {
                Connection connection =
                        admin.createInlineConnection(workspaceId, body.kind(), inline, CurrentAccount.requireId());
                yield ResponseEntity.ok(InitiateConnectionResponseDTO.linked(connection.getId()));
            }
        };
    }

    /**
     * Resource-oriented lifecycle transition: {@code ACTIVE} (reactivate), {@code SUSPENDED}
     * (suspend), or {@code UNINSTALLED} (disconnect). Disconnecting erases the integration's mirrored
     * data and then, best effort, removes what it installed at the provider; if the erase fails, the
     * connection is left unchanged. {@code PENDING} is internal to the OAuth handshake and rejected as
     * a bad request; illegal transitions surface as 409 via the state machine.
     */
    @PatchMapping("/{id}/status")
    @Operation(operationId = "updateConnectionStatus")
    @Audited(ledger = AuditLedger.CONNECTION_AUDIT)
    public ResponseEntity<ConnectionSummaryDTO> updateStatus(
            WorkspaceContext workspace,
            @PathVariable Long id,
            @RequestBody @Valid @NotNull UpdateConnectionStatusRequestDTO body,
            @Nullable Authentication authentication) {
        Connection connection = admin.findInWorkspaceOrThrow(workspace.id(), id);
        IntegrationState target = body.state();
        String eventType = switch (target) {
            case ACTIVE -> "REACTIVATE";
            case SUSPENDED -> "SUSPEND";
            case UNINSTALLED -> "DISCONNECT";
            case PENDING -> throw new InvalidInputException("An admin cannot set a connection to the state PENDING.");
        };

        String correlationId = eventType.toLowerCase(Locale.ROOT) + "-" + connection.getId() + "-" + UUID.randomUUID();
        TransitionRequest request = TransitionRequest.byAccount(
                target, eventType, "ADMIN", CurrentAccount.requireId(), correlationId, body.reason());
        Connection updated = target == IntegrationState.UNINSTALLED
                ? connectionService.disconnect(connection, request, strategies.get(connection.getKind()))
                : connectionService.transition(connection, request);
        return ResponseEntity.ok(ConnectionSummaryDTO.from(updated));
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
