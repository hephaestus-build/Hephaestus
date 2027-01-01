package de.tum.cit.aet.hephaestus.operations.recovery;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimitExempt;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.sessions.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.signin.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreBarrier;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreBarrierReport;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreBarrierReport.RestoreBarrierDTO;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreChecks;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AdminAction;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Instance admins can read the restore barrier, stop its checks and hold sends again. */
@RestController
@ConditionalOnServerRole
@RequestMapping("/admin/restore-barrier")
@Tag(name = "Restore Barrier", description = "The sends that a database restore held, and their checks")
@RequireInstanceAdmin
@RequiredArgsConstructor
public class RestoreBarrierAdminController {
    private final RestoreBarrierReport report;
    private final RestoreChecks checks;
    private final AuditLog audit;

    public record RestoreChecksStoppedDTO(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int stopped,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long stillPending) {}

    @GetMapping
    @Operation(operationId = "adminGetRestoreBarrier", summary = "Get the restore barrier and the sends it marked")
    public RestoreBarrierDTO get(
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "" + RestoreBarrierReport.PAGE) @Min(1) @Max(RestoreBarrierReport.PAGE)
                    int size) {
        return report.read(cursor, size);
    }

    public record HoldRestoreSendsRequestDTO(
            @NonNull @NotNull @Schema(implementation = String.class, description = "The heldSince string as read")
            Instant heldSince,

            @Schema(implementation = String.class, description = "The liftedAt string as read, or null while held")
            @Nullable
            Instant liftedAt) {}

    public record RestoreHoldRaisedDTO(
            @NonNull @Schema(implementation = String.class) Instant heldSince,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int marked) {}

    @PostMapping("/hold")
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "RESTORE_HOLD_RAISED")
    @Operation(
            operationId = "adminHoldRestoreSends",
            summary = "Hold sends again from now",
            description = "Needs an instance admin with a recent sign-in. Marks the live sends of every workspace. "
                    + "Sends whose checks were stopped stay stopped.")
    @ApiResponse(
            responseCode = "200",
            description = "The new hold and the count of marked sends",
            content =
                    @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = RestoreHoldRaisedDTO.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The hold is still up, or the barrier changed",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "The audit trail is unavailable, and no new hold started",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public RestoreHoldRaisedDTO hold(@Valid @RequestBody HoldRestoreSendsRequestDTO body) {
        var raised = checks.hold(body.heldSince(), body.liftedAt(), hold -> auditHold(body, hold))
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.CONFLICT, "The held sends changed. Read the list again."));
        return new RestoreHoldRaisedDTO(raised.heldSince(), raised.marked());
    }

    private void auditHold(HoldRestoreSendsRequestDTO previous, RestoreBarrier.Raised raised) {
        if (!audit.adminAction(new AdminAction.RestoreHoldRaised(
                CurrentAccount.requireId(),
                raised.heldSince(),
                raised.marked(),
                previous.heldSince(),
                previous.liftedAt())))
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "The audit trail is unavailable. Try again in a moment.");
    }

    public record ConfirmRestoreHoldRequestDTO(
            @NonNull @NotNull @Schema(implementation = String.class, description = "The heldSince string as read")
            Instant heldSince) {}

    @PostMapping("/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "RESTORE_HOLD_CONFIRMED")
    @Operation(operationId = "adminConfirmRestoreHold", summary = "Release the restore hold after all checks finish")
    @ApiResponse(responseCode = "204", description = "The instance admin confirmed the hold")
    @ApiResponse(
            responseCode = "409",
            description = "The hold changed or checks are pending",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "The audit trail is unavailable. The hold stays in effect.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public void confirm(@Valid @RequestBody ConfirmRestoreHoldRequestDTO body) {
        if (!checks.confirm(body.heldSince(), () -> {
            if (!audit.adminAction(new AdminAction.RestoreHoldConfirmed(CurrentAccount.requireId(), body.heldSince())))
                throw new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE, "The audit trail is unavailable. Try again in a moment.");
        }))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "The hold changed or checks are still pending. Read the list again.");
    }

    public record StopRestoreChecksRequestDTO(
            @NonNull
            @NotNull
            @Schema(
                    implementation = String.class,
                    description = "The heldSince of the barrier whose checks to stop, unchanged as read")
            Instant heldSince) {}

    @RateLimitExempt(reason = "ends pending checks and sends nothing itself")
    @PostMapping("/stop-checks")
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "RESTORE_CHECKS_STOPPED")
    @Operation(
            operationId = "adminStopRestoreChecks",
            summary = "End the pending restore checks as unproven",
            description = "Needs an instance admin with a recent sign-in. Each pending check of the named barrier ends"
                    + " as unproven, and its send is not sent. A new hold leaves stopped sends alone. A check under a live attempt stays"
                    + " pending and counts in stillPending: wait for the attempt to end, then stop again.")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content =
                    @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = RestoreChecksStoppedDTO.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The named barrier is lifted, or a later restore raised a new one",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "The audit trail is unavailable, and no check ended",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public RestoreChecksStoppedDTO stopChecks(@Valid @RequestBody StopRestoreChecksRequestDTO body) {
        var plan = checks.planStop(body.heldSince())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.CONFLICT, "The restore barrier changed. Read it again."));
        // The audit event comes first: the stop takes one transaction per check, so the event cannot share one with
        // them, and a stop that the audit trail cannot record ends nothing. A stop with nothing to end changes nothing.
        if (!plan.checks().isEmpty()
                && !audit.adminAction(new AdminAction.RestoreChecksStopped(
                        CurrentAccount.requireId(),
                        plan.heldSince(),
                        plan.checks().size())))
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "The audit trail is unavailable. Try again in a moment.");
        var result = checks.stop(plan);
        return new RestoreChecksStoppedDTO(result.stopped(), result.stillPending());
    }
}
