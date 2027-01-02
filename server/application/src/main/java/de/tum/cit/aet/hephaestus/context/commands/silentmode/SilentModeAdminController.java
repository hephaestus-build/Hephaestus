package de.tum.cit.aet.hephaestus.context.commands.silentmode;

import de.tum.cit.aet.hephaestus.accounts.account.access.EarlierPasskeyCheckSuffices;
import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequireOrganizationAdmin;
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
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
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
@RequestMapping("/admin/settings/silent-mode")
@Tag(name = "Organization Settings", description = "Settings for this organization")
@RequireOrganizationAdmin
@RequiredArgsConstructor
public class SilentModeAdminController {
    private final SilentModeService silentMode;

    /** Silent mode with the tag that a request to turn it off must name in {@code If-Match}. */
    public record SilentModeDTO(
            @NonNull Boolean engaged,
            @NonNull String etag,
            @Nullable String reason,
            @Nullable Instant changedAt,
            @Nullable Long changedByAccountId) {}

    public record UpdateSilentModeRequestDTO(
            // Boxed on purpose: a primitive would let Jackson default a missing field to false, silently
            // releasing the brake on a malformed request.
            @NonNull @NotNull Boolean engaged,
            @Nullable @Size(max = 500) String reason) {}

    @GetMapping
    @Operation(summary = "Get the silent mode of this organization", operationId = "adminGetSilentMode")
    public ResponseEntity<SilentModeDTO> get() {
        return response(silentMode.current());
    }

    @PatchMapping
    @Operation(
            summary = "Engage or release the silent mode of this organization",
            operationId = "adminUpdateSilentMode")
    @ApiResponse(
            responseCode = "200",
            description = "Silent Mode updated",
            content = @Content(schema = @Schema(implementation = SilentModeDTO.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The emergency stop is on, so silent mode cannot be turned off",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "412",
            description = "The supplied ETag is stale",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "428",
            description = "If-Match is required when releasing Silent Mode",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @EarlierPasskeyCheckSuffices(
            reason = "turning silent mode on is the emergency brake; turning it off asks for a new passkey check in"
                    + " SilentModeService.turnOff")
    @RecentSignInExempt(
            reason = "turning silent mode on is the emergency brake, and a sign-in prompt would delay it;"
                    + " turning it off asks in SilentModeService.turnOff")
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "SILENT_MODE_CHANGED")
    public ResponseEntity<SilentModeDTO> updateSilentMode(
            @Parameter(description = "ETag of the last read; required when releasing Silent Mode")
                    @RequestHeader(name = HttpHeaders.IF_MATCH, required = false)
                    @Nullable
                    String ifMatch,
            @Valid @RequestBody UpdateSilentModeRequestDTO body) {
        long actor = CurrentAccount.requireId();
        return response(
                body.engaged()
                        ? silentMode.turnOn(body.reason(), actor)
                        : silentMode.turnOff(actor, ifMatch == null ? null : EntityTagPrecondition.parse(ifMatch)));
    }

    private static ResponseEntity<SilentModeDTO> response(SilentModeState state) {
        String etag = EntityTagPrecondition.format(state.tag());
        return ResponseEntity.ok()
                .eTag(etag)
                .body(new SilentModeDTO(
                        state.engaged(), etag, state.reason(), state.changedAt(), state.changedByAccountId()));
    }
}
