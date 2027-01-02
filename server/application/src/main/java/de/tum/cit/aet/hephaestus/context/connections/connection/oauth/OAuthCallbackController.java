package de.tum.cit.aet.hephaestus.context.connections.connection.oauth;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectAttempt;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionCompletion;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionDataKeptException;
import de.tum.cit.aet.hephaestus.context.connections.connection.OAuthBrowserBinding;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectFailure;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectRefusedException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy.ConnectFinalization;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionTarget;
import de.tum.cit.aet.hephaestus.context.connections.integrations.RedirectConnectionStrategy;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.MaintenanceInProgressException;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import de.tum.cit.aet.hephaestus.platform.web.errors.PublicAddressNotConfirmedException;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Vendor OAuth redirect ingress at {@code /oauth/callback/{kind}}. Unauthenticated —
 * identity comes from the HMAC-signed {@code state} param. Browsers get 302 redirects
 * on both success and failure; only {@code Accept: application/json} requests get
 * 4xx JSON.
 */
@ConditionalOnServerRole
@RestController
@RequestMapping("/oauth/callback")
@ApiResponse(
        responseCode = "302",
        description = "The page that says whether the integration is connected",
        headers =
                @Header(
                        name = HttpHeaders.LOCATION,
                        required = true,
                        schema = @Schema(type = "string", format = "uri")),
        content = @Content)
@ApiResponse(
        responseCode = "400",
        description = "The caller accepts only JSON, and the request or the provider ended the connection",
        content =
                @Content(
                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                        schema = @Schema(implementation = ProblemDetail.class)))
@ApiResponse(
        responseCode = "403",
        description = "The caller accepts only JSON, and the person who started may not connect tools in the workspace",
        content =
                @Content(
                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                        schema = @Schema(implementation = ProblemDetail.class)))
@ApiResponse(
        responseCode = "404",
        description = "The caller accepts only JSON, and this server has no such integration or the workspace is gone",
        content =
                @Content(
                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                        schema = @Schema(implementation = ProblemDetail.class)))
@ApiResponse(
        responseCode = "409",
        description =
                "The caller accepts only JSON, and the workspace was busy, or the connection changed in the meantime or belongs to another workspace",
        content =
                @Content(
                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                        schema = @Schema(implementation = ProblemDetail.class)))
@ApiResponse(
        responseCode = "503",
        description = "The caller accepts only JSON, and Hephaestus is updating",
        content =
                @Content(
                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                        schema = @Schema(implementation = ProblemDetail.class)))
public class OAuthCallbackController {

    /**
     * Each failure sends its reason code. The web app has the text for the code, so the address
     * carries no text. A caller that accepts only JSON also gets a sentence. The message of a provider or a
     * library is never that sentence: it is written for developers, and it can name internal values.
     */
    private static final String TRANSITION_CONFLICT =
            "The connection changed while you connected it. Reload the integration page and try again.";

    private static final Logger log = LoggerFactory.getLogger(OAuthCallbackController.class);

    private final OAuthStateService oauthStateService;
    private final ConnectionCompletion callbackService;
    /** By the last segment of the callback address. Anyone can write that segment, so it is only looked up here. */
    private final Map<String, RedirectConnectionStrategy> strategies;

    private final OAuthCallbackProperties properties;

    public OAuthCallbackController(
            OAuthStateService oauthStateService,
            ConnectionCompletion callbackService,
            List<RedirectConnectionStrategy> strategyBeans,
            OAuthCallbackProperties properties) {
        this.oauthStateService = oauthStateService;
        this.callbackService = callbackService;
        this.strategies = strategyBeans.stream()
                .collect(Collectors.toUnmodifiableMap(s -> s.kind().path(), s -> s, (a, b) -> {
                    throw new IllegalStateException("Duplicate RedirectConnectionStrategy for kind=" + a.kind()
                            + ": "
                            + a.getClass()
                            + " vs "
                            + b.getClass());
                }));
        this.properties = properties;
    }

    @RateLimited(RateLimit.OPEN_REQUEST)
    @GetMapping("/{kind}")
    @PreAuthorize("permitAll()")
    public ResponseEntity<?> callbackGet(
            @PathVariable String kind,
            @RequestParam Map<String, String> allParams,
            HttpServletRequest request,
            HttpServletResponse response) {
        return handleCallback(kind, allParams.get("state"), allParams.get("error"), allParams, request, response);
    }

    /** Package-visible for unit tests. */
    ResponseEntity<?> handleCallback(
            String kindPathSegment,
            @Nullable String state,
            @Nullable String vendorError,
            Map<String, String> allParams,
            HttpServletRequest request,
            HttpServletResponse response) {
        boolean wantsJson = wantsJson(request);
        if (state != null && !state.isBlank()) {
            // A state is used once, whatever happens next.
            OAuthBrowserBinding.release(response, state);
        }
        RedirectConnectionStrategy strategy = strategies.get(kindPathSegment.toLowerCase(Locale.ROOT));
        if (strategy == null) {
            log.info("OAuth callback for unknown kind path segment: {}", sanitize(kindPathSegment));
            return failure(
                    kindPathSegment,
                    ConnectFailure.UNKNOWN_KIND,
                    "This integration is not available on this instance.",
                    HttpStatus.NOT_FOUND,
                    wantsJson);
        }
        IntegrationKind kind = strategy.kind();

        if (vendorError != null && !vendorError.isBlank()) {
            // The provider's error and its description arrive in the query, so anyone can write them into a link.
            // The page shows its own sentence for our code; the log keeps the provider's code.
            log.info("OAuth callback for kind={} carried a provider error: {}", kind, sanitize(vendorError));
            boolean denied = "access_denied".equals(vendorError);
            var cancelled = failure(
                    kind.name(),
                    denied ? ConnectFailure.ACCESS_DENIED : ConnectFailure.PROVIDER_ERROR,
                    denied
                            ? "You cancelled the connection. Start it again to connect."
                            : "The provider refused the connection. Start it again.",
                    HttpStatus.BAD_REQUEST,
                    wantsJson);
            // Cancellation needs no state; only a verified binding can supply workspace return context.
            if (!wantsJson && state != null && !state.isBlank() && OAuthBrowserBinding.startedHere(request, state)) {
                try {
                    var binding = oauthStateService.consume(state);
                    if (binding.kind().equals(kind)) {
                        return workspaceRedirect(cancelled, binding);
                    }
                } catch (IllegalArgumentException | ConcurrencyFailureException ignored) {
                    return cancelled;
                }
            }
            return cancelled;
        }

        if (state == null || state.isBlank()) {
            Optional<String> landing = strategy.providerInitiatedLanding(allParams == null ? Map.of() : allParams);
            if (landing.isPresent()) {
                return redirect(properties.applicationUrl(landing.get()));
            }
            log.info("OAuth callback for kind={} missing state parameter", kind);
            return failure(
                    kind.name(),
                    ConnectFailure.MISSING_STATE,
                    "The state parameter is required.",
                    HttpStatus.BAD_REQUEST,
                    wantsJson);
        }
        if (!OAuthBrowserBinding.startedHere(request, state)) {
            // Another browser, a reload of a finished callback, an expired flow and a forged state all end here, so
            // the text names no cause. The state stays usable for the browser that started the flow.
            log.warn("OAuth callback for kind={} arrived without the browser binding of its state", kind);
            return failure(
                    kind.name(),
                    ConnectFailure.BROWSER_UNCONFIRMED,
                    "Hephaestus could not confirm that this browser started the connection. Start it again from"
                            + " Hephaestus in this browser.",
                    HttpStatus.BAD_REQUEST,
                    wantsJson);
        }
        ConnectAttempt binding;
        try {
            binding = oauthStateService.consume(state);
        } catch (IllegalArgumentException e) {
            // The response explains the rejection; the log keeps the kind and failure class only.
            log.warn(
                    "OAuth callback for kind={} rejected state: {}",
                    kind,
                    e.getClass().getSimpleName());
            return failure(
                    kind.name(),
                    ConnectFailure.INVALID_STATE,
                    "This connection link expired or was already used. Start the connection again.",
                    HttpStatus.BAD_REQUEST,
                    wantsJson);
        } catch (ConcurrencyFailureException e) {
            log.warn(
                    "OAuth callback rejected: reason=busy, kind={}, error={}",
                    kind,
                    e.getClass().getSimpleName());
            return failure(
                    kind.name(),
                    ConnectFailure.BUSY,
                    "Your account was busy, so nothing was connected. Start the connection again.",
                    HttpStatus.CONFLICT,
                    wantsJson);
        }

        if (!binding.kind().equals(kind)) {
            log.warn(
                    "OAuth state-kind mismatch: path={} stateKind={} workspace={}",
                    kind,
                    binding.kind(),
                    binding.workspaceId());
            return failure(
                    kind.name(),
                    ConnectFailure.KIND_MISMATCH,
                    "This connection link belongs to another integration. Start the connection again.",
                    HttpStatus.BAD_REQUEST,
                    wantsJson);
        }
        Map<String, String> params = allParams == null ? Map.of() : allParams;
        // The address names no workspace, so the verified state binds it.
        return OrganizationJobs.workspace(binding.workspaceId())
                .call(() -> finish(strategy, binding, params, wantsJson));
    }

    private ResponseEntity<?> finish(
            RedirectConnectionStrategy strategy,
            ConnectAttempt binding,
            Map<String, String> allParams,
            boolean wantsJson) {
        IntegrationKind kind = binding.kind();
        @Nullable Connection connection;
        try {
            // First, so that a person who may no longer connect learns nothing about the connection.
            callbackService.requireAdmin(binding);
            connection = callbackService.findAttemptConnection(binding);
        } catch (MaintenanceInProgressException updating) {
            // The provider's code is not used yet, so the person starts again after the update.
            log.info("OAuth callback for kind={} arrived during a database migration", kind);
            return workspaceRedirect(
                    failure(
                            kind.name(),
                            ConnectFailure.MAINTENANCE,
                            "Hephaestus was updating, so the connection did not finish. Start it again in a few"
                                    + " minutes.",
                            HttpStatus.SERVICE_UNAVAILABLE,
                            wantsJson),
                    binding);
        } catch (EntityNotFoundException e) {
            return workspaceGone(kind, wantsJson);
        } catch (AccessForbiddenException e) {
            return notAllowed(binding, wantsJson);
        } catch (ConcurrencyFailureException e) {
            return busy(binding, e, wantsJson);
        } catch (IllegalStateException superseded) {
            return failure(
                    kind.name(),
                    ConnectFailure.SUPERSEDED,
                    "The connection changed after you started. Start a new one.",
                    HttpStatus.CONFLICT,
                    wantsJson);
        }
        try {
            callbackService.validateKnownCallbackTarget(binding, connection, allParams);
        } catch (IllegalStateException
                | ConnectionCompletion.InstanceConnectedElsewhereException
                | ConnectionDataKeptException refused) {
            return workspaceRedirect(refusedTarget(kind, refused, wantsJson), binding);
        }
        ConnectionTarget target = new ConnectionTarget(
                kind, binding.workspaceId(), connection == null ? null : connection.getId(), binding.appId());

        ConnectFinalization result;
        try {
            Map<String, String> callbackParams = new HashMap<>(allParams);
            callbackParams.remove("state");
            result = strategy.finalizeConnect(target, callbackParams);
        } catch (PublicAddressNotConfirmedException refused) {
            log.info("OAuth callback for kind={} waits for the confirmation of the public address", kind);
            return workspaceRedirect(
                    failure(
                            kind.name(),
                            ConnectFailure.PUBLIC_ADDRESS_NOT_CONFIRMED,
                            "The connection did not finish. An instance admin must confirm this server's address"
                                    + " first. Then start it again.",
                            HttpStatus.CONFLICT,
                            wantsJson),
                    binding);
        } catch (RuntimeException e) {
            log.warn(
                    "Strategy.finalizeConnect threw for kind={} workspace={}: {}",
                    kind,
                    binding.workspaceId(),
                    e.getClass().getSimpleName());
            return workspaceRedirect(
                    failure(
                            kind.name(),
                            ConnectFailure.STRATEGY_ERROR,
                            "The provider did not finish the connection. Start it again.",
                            HttpStatus.BAD_REQUEST,
                            wantsJson),
                    binding);
        }

        try {
            return workspaceRedirect(
                    switch (result) {
                        case ConnectFinalization.Completed c ->
                            handleCompleted(connection, c, binding, kind, wantsJson);
                        case ConnectFinalization.Failed f -> handleFailed(kind, binding, f, wantsJson);
                    },
                    binding);
        } catch (EntityNotFoundException e) {
            return workspaceGone(kind, wantsJson);
        } catch (AccessForbiddenException e) {
            return notAllowed(binding, wantsJson);
        } catch (ConcurrencyFailureException e) {
            return busy(binding, e, wantsJson);
        }
    }

    private ResponseEntity<?> handleCompleted(
            @Nullable Connection connection,
            ConnectFinalization.Completed completed,
            ConnectAttempt binding,
            IntegrationKind kind,
            boolean wantsJson) {
        Connection stored;
        try {
            stored = connection == null
                    ? callbackService.completeFirstConnection(binding, completed)
                    : callbackService.completeConnection(connection, completed, binding.actorAccountId());
        } catch (ConnectRefusedException e) {
            return handleFailed(kind, binding, e.refusal(), wantsJson);
        } catch (ConnectionCompletion.InstanceConnectedElsewhereException | ConnectionDataKeptException e) {
            return refusedTarget(kind, e, wantsJson);
        } catch (ResponseStatusException pendingResource) {
            if (pendingResource.getStatusCode().value() != 409) throw pendingResource;
            return failure(
                    kind.name(),
                    ConnectFailure.PROVIDER_RESOURCE_PENDING,
                    pendingResource.getReason(),
                    HttpStatus.CONFLICT,
                    wantsJson);
        } catch (IllegalStateException e) {
            log.warn(
                    "OAuth complete rejected: workspace={}, kind={}, error={}",
                    binding.workspaceId(),
                    kind,
                    e.getClass().getSimpleName());
            return refusedTarget(kind, e, wantsJson);
        }
        var landing = UriComponentsBuilder.fromUriString(properties.successRedirect())
                .queryParam("kind", kind.name())
                .queryParam("connectionId", stored.getId());
        return redirect(landing.build(true).toUriString());
    }

    private ResponseEntity<?> workspaceGone(IntegrationKind kind, boolean wantsJson) {
        return failure(
                kind.name(),
                ConnectFailure.WORKSPACE_NOT_FOUND,
                "The workspace was deleted or is being deleted.",
                HttpStatus.NOT_FOUND,
                wantsJson);
    }

    /** Names no workspace to return to: its integration page no longer opens for this person. */
    private ResponseEntity<?> notAllowed(ConnectAttempt binding, boolean wantsJson) {
        log.warn(
                "OAuth callback rejected: reason=notAdmin, workspace={}, kind={}, account={}",
                binding.workspaceId(),
                binding.kind(),
                binding.actorAccountId());
        return failure(
                binding.kind().name(),
                ConnectFailure.NOT_ALLOWED,
                "You can no longer connect integrations in this workspace. Ask a workspace admin to connect it.",
                HttpStatus.FORBIDDEN,
                wantsJson);
    }

    /** Another change held the workspace, the account or the connection too long, so the completion rolled back. */
    private ResponseEntity<?> busy(ConnectAttempt binding, ConcurrencyFailureException failure, boolean wantsJson) {
        log.warn(
                "OAuth callback rejected: reason=busy, workspace={}, kind={}, error={}",
                binding.workspaceId(),
                binding.kind(),
                failure.getClass().getSimpleName());
        return workspaceRedirect(
                failure(
                        binding.kind().name(),
                        ConnectFailure.BUSY,
                        "The workspace was busy, so nothing was connected. Start the connection again.",
                        HttpStatus.CONFLICT,
                        wantsJson),
                binding);
    }

    /** Only the two refusals whose message is written for a person send it. */
    private ResponseEntity<?> refusedTarget(IntegrationKind kind, RuntimeException refused, boolean wantsJson) {
        return switch (refused) {
            case ConnectionCompletion.InstanceConnectedElsewhereException elsewhere ->
                failure(
                        kind.name(),
                        ConnectFailure.CONNECTED_ELSEWHERE,
                        elsewhere.getMessage(),
                        HttpStatus.CONFLICT,
                        wantsJson);
            case ConnectionDataKeptException kept ->
                failure(
                        kind.name(),
                        ConnectFailure.REMOVED_DATA_KEPT,
                        kept.getMessage(),
                        HttpStatus.CONFLICT,
                        wantsJson);
            default ->
                failure(
                        kind.name(),
                        ConnectFailure.TRANSITION_CONFLICT,
                        TRANSITION_CONFLICT,
                        HttpStatus.CONFLICT,
                        wantsJson);
        };
    }

    private ResponseEntity<?> handleFailed(
            IntegrationKind kind, ConnectAttempt binding, ConnectFinalization.Failed failed, boolean wantsJson) {
        log.warn("OAuth callback failed for kind={} workspace={}: {}", kind, binding.workspaceId(), failed.reason());
        // Each connection strategy writes its failure reasons for the person who connects.
        return failure(kind.name(), failed.failure(), failed.reason(), HttpStatus.BAD_REQUEST, wantsJson);
    }

    /**
     * Browser path: 302 to {@code failureRedirect} with {@code status|reason|kind} query params.
     * JSON path ({@code Accept: application/json}): an RFC-7807 {@code application/problem+json} body
     * ({@code detail} = description, {@code callbackError} member) with the given
     * status so curl / devtools / E2E suites surface the failure clearly.
     */
    private ResponseEntity<?> failure(
            @Nullable String kind,
            ConnectFailure error,
            @Nullable String description,
            HttpStatus jsonStatus,
            boolean wantsJson) {
        if (wantsJson) {
            return problemDetail(error, description, jsonStatus);
        }
        return redirect(buildFailureRedirect(kind, error));
    }

    private String buildFailureRedirect(@Nullable String kind, ConnectFailure error) {
        String base = properties.resolvedFailureRedirect();
        StringBuilder sb = new StringBuilder(base);
        sb.append(base.indexOf('?') < 0 ? '?' : '&');
        sb.append("reason=").append(URLEncoder.encode(error.code(), StandardCharsets.UTF_8));
        if (kind != null) {
            sb.append("&kind=").append(URLEncoder.encode(kind, StandardCharsets.UTF_8));
        }
        return sb.toString();
    }

    /** Adds the workspace that started the connect, so the application can open the page of the tool there. */
    private ResponseEntity<?> workspaceRedirect(ResponseEntity<?> response, ConnectAttempt binding) {
        var location = response.getHeaders().getLocation();
        if (location == null) {
            return response;
        }
        String slug;
        try {
            slug = callbackService.workspaceSlug(binding.workspaceId());
        } catch (EntityNotFoundException e) {
            return workspaceGone(binding.kind(), false);
        }
        String target = UriComponentsBuilder.fromUri(location)
                .queryParam("workspaceSlug", slug)
                .build(true)
                .toUriString();
        return redirect(target);
    }

    private ResponseEntity<?> redirect(String location) {
        HttpHeaders headers = new HttpHeaders();
        headers.setLocation(URI.create(location));
        return new ResponseEntity<>(headers, HttpStatus.FOUND);
    }

    /** True iff the caller wants JSON (curl/devtools): {@code Accept} contains application/json AND not text/html. */
    private static boolean wantsJson(HttpServletRequest request) {
        String accept = request.getHeader(HttpHeaders.ACCEPT);
        if (accept == null) return false;
        String lower = accept.toLowerCase(Locale.ROOT);
        return lower.contains("application/json") && !lower.contains("text/html");
    }

    /**
     * RFC-7807 {@code application/problem+json} body for an OAuth-callback failure, matching the
     * project's central error-handling contract. {@code callbackError} names the failure as data, with
     * the same value as the browser redirect's {@code reason}.
     */
    private static ResponseEntity<ProblemDetail> problemDetail(
            ConnectFailure error, @Nullable String description, HttpStatus status) {
        ProblemDetail pd = ProblemType.OAUTH_CALLBACK_FAILED.problem(
                status, "OAuth callback failed", description != null ? description : error.code());
        pd.setProperty("callbackError", error.code());
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(pd);
    }

    @Nullable
    private static String sanitize(@Nullable String input) {
        if (input == null) return null;
        String stripped = input.replaceAll("[\\p{Cntrl}]", "_");
        return stripped.length() > 200 ? stripped.substring(0, 200) + "…" : stripped;
    }
}
