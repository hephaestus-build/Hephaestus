package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimitExempt;
import de.tum.cit.aet.hephaestus.accounts.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Lists only installation events that no workspace owns yet. The records of a workspace have their own
 * workspace-scoped API.
 */
@RestController
@ConditionalOnServerRole
@RequireInstanceAdmin
@RequestMapping("/admin/failed-events")
@Validated
@ApiResponse(
        responseCode = "403",
        description = "The account is not an instance admin, or must sign in again",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
public class InstanceFailedEventController {
    private final FailedEventService service;
    private final FailedEventReplayService replays;

    public InstanceFailedEventController(FailedEventService service, FailedEventReplayService replays) {
        this.service = service;
        this.replays = replays;
    }

    @GetMapping
    @Operation(operationId = "listInstanceFailedEvents", summary = "List unassigned installation failed events")
    @ApiResponse(responseCode = "200", description = "A page of failed events, oldest first")
    @ApiResponse(
            responseCode = "400",
            description = "The cursor is not valid",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public CursorPageDTO<FailedEventDTO> list(
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "100") @Min(1) @Max(100) int size) {
        return service.listInstallation(cursor, size);
    }

    @RateLimitExempt(reason = "queues one stored event, which must fail again before anyone can replay it again")
    @PostMapping("/{id}/replays")
    @Operation(operationId = "replayInstanceFailedEvent", summary = "Replay an unassigned installation failed event")
    @ApiResponse(responseCode = "200", description = "The failed event, which waits to be processed again")
    @ApiResponse(
            responseCode = "404",
            description = "No unassigned failed event has this ID",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "The replay could not be recorded, so nothing changed",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "INSTANCE_EVENT_REPLAYED")
    @RequiresRecentSignIn
    public FailedEventDTO replay(@PathVariable Long id) {
        return replays.replayInstallation(id, actorId());
    }

    private static Long actorId() {
        return SecurityUtils.getCurrentAccountId()
                .orElseThrow(() -> new AccessDeniedException("An account is required"));
    }
}
