package de.tum.cit.aet.hephaestus.context.commands.emergencystop;

import de.tum.cit.aet.hephaestus.accounts.account.access.EarlierPasskeyCheckSuffices;
import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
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

    public record EmergencyStopDTO(
            @NonNull Boolean engaged,

            @Schema(description = "The value that a release names in If-Match") @NonNull
            String etag,

            @Schema(description = "When an admin stopped the instance last, also after the release") @Nullable
            Instant stoppedAt) {}

    @GetMapping
    @Operation(summary = "Get the emergency stop of the instance", operationId = "adminGetEmergencyStop")
    public ResponseEntity<EmergencyStopDTO> get() {
        return response(stop.current());
    }

    @PutMapping
    @Operation(
            summary = "Stop reviews, model calls and sends in every workspace",
            description = "Running reviews end and keep the results that they have. Hephaestus never starts them again"
                    + " by itself. Silent mode goes on too.",
            operationId = "adminTurnOnEmergencyStop")
    @EarlierPasskeyCheckSuffices(reason = "the emergency stop protects people and must not wait")
    @RecentSignInExempt(reason = "a sign-in prompt would delay the emergency stop; the release asks for one")
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "EMERGENCY_STOP_CHANGED")
    public ResponseEntity<EmergencyStopDTO> turnOn() {
        return response(stop.turnOn(CurrentAccount.requireId()));
    }

    @DeleteMapping
    @Operation(
            summary = "Release the emergency stop",
            description =
                    "Reviews that wait can start. Nothing that the stop ended or held back comes back. Silent mode"
                            + " stays on.",
            operationId = "adminReleaseEmergencyStop")
    @ApiResponse(responseCode = "200", description = "The emergency stop is off")
    @ApiResponse(
            responseCode = "412",
            description = "The supplied ETag is stale",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "428",
            description = "If-Match is required",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "EMERGENCY_STOP_CHANGED")
    public ResponseEntity<EmergencyStopDTO> release(
            @Parameter(description = "ETag of the last read")
                    @RequestHeader(name = HttpHeaders.IF_MATCH, required = false)
                    @Nullable
                    String ifMatch) {
        return response(stop.turnOff(
                CurrentAccount.requireId(), ifMatch == null ? null : EntityTagPrecondition.parse(ifMatch)));
    }

    private static ResponseEntity<EmergencyStopDTO> response(EmergencyStopService.State state) {
        String etag = EntityTagPrecondition.format(state.tag());
        return ResponseEntity.ok().eTag(etag).body(new EmergencyStopDTO(state.on(), etag, state.lastOn()));
    }
}
