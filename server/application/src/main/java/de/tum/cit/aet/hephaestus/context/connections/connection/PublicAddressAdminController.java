package de.tum.cit.aet.hephaestus.context.connections.connection;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequiresRecentSignIn;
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
import jakarta.validation.constraints.NotBlank;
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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Instance admins confirm the public address that the database belongs to, and hold provider changes. */
@RestController
@ConditionalOnServerRole
@RequestMapping("/admin/settings/public-address")
@Tag(name = "Instance Settings")
@RequireInstanceAdmin
@RequiredArgsConstructor
@ApiResponse(
        responseCode = "401",
        description = "Sign in to continue",
        content =
                @Content(
                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                        schema = @Schema(implementation = ProblemDetail.class)))
@ApiResponse(
        responseCode = "403",
        description = "The account is not an instance admin, or a change needs a recent sign-in",
        content =
                @Content(
                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                        schema = @Schema(implementation = ProblemDetail.class)))
public class PublicAddressAdminController {
    private final PublicAddressService addresses;

    /** Both addresses with the revision that a confirmation must name in {@code If-Match}. */
    public record PublicAddressDTO(
            @NonNull @Schema(description = "The public address that this server is configured with")
            String configuredAddress,

            @Schema(description = "The public address that the database belongs to; absent when none is stored")
            @Nullable
            String storedAddress,

            @Schema(description = "When an instance admin confirmed storedAddress; absent when a server stored it")
            @Nullable
            Instant confirmedAt,

            @NonNull ProviderChangesState state,
            @NonNull String etag) {}

    public record ConfirmPublicAddressRequestDTO(
            @JsonProperty(required = true)
            @NonNull
            @NotBlank
            @Size(max = 512)
            @Schema(description = "The configuredAddress as read")
            String address) {}

    @GetMapping
    @Operation(
            operationId = "adminGetPublicAddress",
            summary = "Get the public address of this server and whether provider changes are stopped")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = PublicAddressDTO.class)))
    public ResponseEntity<PublicAddressDTO> get() {
        return response(addresses.current());
    }

    @PutMapping
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "PUBLIC_ADDRESS_CONFIRMED")
    @Operation(
            operationId = "adminConfirmPublicAddress",
            summary = "Confirm that this instance moved to its configured address",
            description = "Needs an instance admin with a recent sign-in. Hephaestus then changes webhooks and tokens"
                    + " at the providers again, and a hold ends.")
    @ApiResponse(
            responseCode = "200",
            description = "Address confirmed",
            content = @Content(schema = @Schema(implementation = PublicAddressDTO.class)))
    @ApiResponse(
            responseCode = "400",
            description = "The request or the revision is not valid",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "This server is configured with another address than the one named",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "412",
            description = "The settings changed after they were loaded",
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
    @ApiResponse(
            responseCode = "503",
            description = "The audit trail is unavailable, and nothing changed",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<PublicAddressDTO> confirm(
            @Parameter(description = "The ETag of the state that the confirmation starts from")
                    @RequestHeader(name = HttpHeaders.IF_MATCH, required = false)
                    @Nullable
                    String ifMatch,
            @Valid @RequestBody ConfirmPublicAddressRequestDTO body) {
        return response(
                addresses.confirm(body.address(), ifMatch == null ? null : EntityTagPrecondition.parse(ifMatch)));
    }

    @PostMapping("/hold")
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "PROVIDER_CHANGES_HELD")
    @Operation(
            operationId = "adminHoldProviderChanges",
            summary = "Hold provider changes until the next confirmation",
            description =
                    "Needs an instance admin with a recent sign-in. Changes that were already sent are not undone."
                            + " A repeat keeps the hold.")
    @ApiResponse(
            responseCode = "200",
            description = "Provider changes are held",
            content = @Content(schema = @Schema(implementation = PublicAddressDTO.class)))
    @ApiResponse(
            responseCode = "503",
            description = "The audit trail is unavailable, and nothing changed",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<PublicAddressDTO> hold() {
        return response(addresses.hold());
    }

    private ResponseEntity<PublicAddressDTO> response(PublicAddress row) {
        String etag = EntityTagPrecondition.format(Long.toString(row.getVersion()));
        var body = new PublicAddressDTO(
                addresses.configuredAddress(),
                row.getPublicAddress(),
                row.getPublicAddressConfirmedAt(),
                addresses.stateOf(row),
                etag);
        return ResponseEntity.ok().eTag(etag).body(body);
    }
}
