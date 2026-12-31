package de.tum.cit.aet.hephaestus.actions.silentmode;

import de.tum.cit.aet.hephaestus.accounts.access.EarlierPasskeyCheckSuffices;
import de.tum.cit.aet.hephaestus.accounts.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@ConditionalOnServerRole
@RestController
@RequestMapping("/admin/settings/emergency-stop")
@Tag(name = "Instance Settings", description = "Instance-wide operator settings")
@RequireInstanceAdmin
@RequiredArgsConstructor
public class EmergencyStopAdminController {
    private final EmergencyStopService stop;

    /** The emergency stop with the tag that a request to end it must name in {@code If-Match}. */
    public record EmergencyStopDTO(
            @NonNull Boolean stopped,
            @NonNull String etag,
            @Nullable Instant stoppedAt) {}

    public record UpdateEmergencyStopRequestDTO(
            // Boxed, so a missing field is refused and never ends the stop.
            @NonNull @NotNull Boolean stopped) {}

    @GetMapping
    @Operation(summary = "Get the emergency stop of the instance", operationId = "adminGetEmergencyStop")
    public ResponseEntity<EmergencyStopDTO> get() {
        return response(stop.current());
    }

    @PatchMapping
    @Operation(summary = "Stop the instance, or end the stop", operationId = "adminUpdateEmergencyStop")
    @ApiResponse(
            responseCode = "200",
            description = "Emergency stop updated",
            content = @Content(schema = @Schema(implementation = EmergencyStopDTO.class)))
    @ApiResponse(
            responseCode = "412",
            description = "The supplied ETag is stale",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "428",
            description = "If-Match is required when ending the emergency stop",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @EarlierPasskeyCheckSuffices(
            reason = "stopping the instance is the emergency brake; ending the stop asks for a new passkey check in"
                    + " EmergencyStopService.release")
    @RecentSignInExempt(
            reason = "stopping the instance is the emergency brake, and a sign-in prompt would delay it;"
                    + " ending the stop asks in EmergencyStopService.release")
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "EMERGENCY_STOP_CHANGED")
    public ResponseEntity<EmergencyStopDTO> updateEmergencyStop(
            @Parameter(description = "ETag of the last read; required when ending the emergency stop")
                    @RequestHeader(name = HttpHeaders.IF_MATCH, required = false)
                    @Nullable
                    String ifMatch,
            @Valid @RequestBody UpdateEmergencyStopRequestDTO body) {
        long actor = CurrentAccount.requireId();
        return response(
                body.stopped()
                        ? stop.stop(actor)
                        : stop.release(actor, ifMatch == null ? null : EntityTagPrecondition.parse(ifMatch)));
    }

    private static ResponseEntity<EmergencyStopDTO> response(EmergencyStopState state) {
        String etag = EntityTagPrecondition.format(state.tag());
        return ResponseEntity.ok()
                .eTag(etag)
                .body(new EmergencyStopDTO(state.stopped(), etag, state.stopped() ? state.stoppedAt() : null));
    }
}
