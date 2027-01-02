package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy.ConnectInitiation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Question;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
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
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * Administrative REST surface for managing per-workspace
 * {@link de.tum.cit.aet.hephaestus.context.connections.connection.Connection} rows: connect and
 * disconnect. {@link ConnectionCatalogController} reads them.
 *
 * <p>Thin HTTP adapter: all repository access lives in {@link ConnectionAdminService};
 * the state machine + audit invariants live in {@link ConnectionLifecycle}; per-kind
 * vendor flows live in {@link ConnectionStrategy} implementations. The controller's
 * only jobs are HTTP wire mapping (DTO ↔ entity) and strategy resolution.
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

    private static final String NEXT_ACTION_EXAMPLE = "{\"nextAction\":{\"type\":\"REDIRECT\","
            + "\"url\":\"https://provider.example.com/authorize?state=example-state\","
            + "\"expiresAt\":\"2026-12-01T09:10:00Z\"}}";

    private final ConnectionAdminService admin;
    private final ConnectionStrategies strategies;
    private final WorkspaceTokens sources;
    private final OAuthBrowserBinding browserBinding;
    private final PublicApiUrls publicApiUrls;

    public ConnectionController(
            ConnectionAdminService admin,
            ConnectionStrategies strategies,
            WorkspaceTokens sources,
            OAuthBrowserBinding browserBinding,
            PublicApiUrls publicApiUrls) {
        this.admin = admin;
        this.sources = sources;
        this.browserBinding = browserBinding;
        this.publicApiUrls = publicApiUrls;
        this.strategies = strategies;
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @PostMapping
    @RequiresRecentSignIn(value = RequiresRecentSignIn.When.INLINE_CREDENTIAL, refusal = "WORKSPACE_TOKEN_CONNECTION")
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
            responseCode = "403",
            description =
                    "The account is not an admin of this workspace or needs a recent sign-in to connect with a token",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The workspace does not exist, or the account cannot open it",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "This account is already connected or cleanup is still in progress",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "422",
            description = "The provider refused the token, or the token does not reach the work of this workspace",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "502",
            description = "The provider gave no answer that confirms or refuses the token",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "The provider limits requests; Retry-After says when to try again",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONNECTION_AUDIT)
    public ResponseEntity<CreateConnectionResultDTO> createConnection(
            WorkspaceContext workspace,
            @Valid @RequestBody CreateConnectionRequest body,
            HttpServletResponse response) {
        ConnectionStrategy strategy = strategies
                .find(body.integration())
                .orElseThrow(() -> new InvalidInputException("This instance cannot connect that integration."));

        long accountId = CurrentAccount.requireId();
        var source = body.source();
        if (source != null) {
            var confirmed = sources.confirmAdditional(new WorkspaceTokens.Request(
                    body.integration(),
                    source.path(),
                    source.accountId(),
                    body.serverUrl(),
                    Objects.requireNonNull(body.token()),
                    source.projects()));
            return connected(workspace, admin.addSource(workspace.id(), body.integration(), confirmed, accountId));
        }
        ConnectInitiation initiation = strategy.initiate(new ConnectionStrategy.InitiateRequest(
                workspace.id(), body.integration(), body.serverUrl(), body.token(), accountId));

        return switch (initiation) {
            case ConnectInitiation.RedirectToVendor redirect -> {
                browserBinding.bind(response, redirect.state());
                yield ResponseEntity.ok(
                        new CreateConnectionResultDTO(null, ConnectionNextActionDTO.redirect(redirect)));
            }
            case ConnectInitiation.CheckToken(Question question) ->
                connected(workspace, body.integration(), sources.install(body.integration(), question), accountId);
            case ConnectInitiation.CheckDisconnected(var candidates) ->
                connected(
                        workspace,
                        body.integration(),
                        sources.reconnect(body.integration(), candidates, Objects.requireNonNull(body.connectionId())),
                        accountId);
        };
    }

    private ResponseEntity<CreateConnectionResultDTO> connected(
            WorkspaceContext workspace, IntegrationKind kind, CheckedConnect checked, long accountId) {
        return connected(workspace, admin.createInlineConnection(workspace.id(), kind, checked, accountId));
    }

    private ResponseEntity<CreateConnectionResultDTO> connected(
            WorkspaceContext workspace, ConnectionAdminService.InlineConnection result) {
        var connected = new CreateConnectionResultDTO(ConnectionSummaryDTO.from(result.connection()), null);
        return result.created()
                ? ResponseEntity.created(publicApiUrls.uri(
                                "/workspaces/{workspaceSlug}/connections/{id}",
                                workspace.slug(),
                                result.connection().getId()))
                        .body(connected)
                : ResponseEntity.ok(connected);
    }

    /** The row stays, as DISCONNECTED: the provider cleanup and a later reconnect need it. */
    @RateLimited(RateLimit.PROVIDER_CALL)
    @DeleteMapping("/{id}")
    @Operation(
            operationId = "disconnectConnection",
            summary = "Disconnect an integration",
            description = "Ends the access of the integration first. Hephaestus then erases what it copied from the "
                    + "integration and asks the provider to remove what it installed there. It tries each of the two "
                    + "again later if it fails. A later read shows the connection in the state `DISCONNECTED`, with "
                    + "`eraseAfter` for as long as its data is stored. If the app was removed at the "
                    + "provider, this erases the data now.")
    @ApiResponse(responseCode = "204", description = "The integration is disconnected")
    @ApiResponse(
            responseCode = "400",
            description = "If-Match is not an entity tag",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "403",
            description = "The account is not an admin of this workspace",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no connection with this ID",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The integration is off on this server, or another change holds the connection",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "412",
            description = "The state of the connection changed after it was read",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "428",
            description = "If-Match is required",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONNECTION_AUDIT)
    @RecentSignInExempt(
            reason =
                    "grants no access, but erases for good what the connection brought: the synced work, or the messages"
                            + " and the channel consent")
    public ResponseEntity<Void> disconnectConnection(
            WorkspaceContext workspace,
            @PathVariable Long id,
            @Parameter(description = "The `etag` of the connection that the admin disconnects", required = true)
                    @RequestHeader(name = HttpHeaders.IF_MATCH, required = false)
                    @Nullable
                    String ifMatch) {
        Connection connection = admin.findInWorkspaceOrThrow(workspace.id(), id);
        EntityTagPrecondition precondition = ifMatch == null ? null : EntityTagPrecondition.parse(ifMatch);
        long accountId = CurrentAccount.requireId();
        admin.disconnect(
                connection,
                accountId,
                Cause.byAccount(
                        "DISCONNECT",
                        "ADMIN",
                        accountId,
                        "disconnect-" + connection.getId() + "-" + UUID.randomUUID(),
                        null),
                strategies.find(connection.getKind()).orElse(null),
                precondition);
        return ResponseEntity.noContent().build();
    }
}
