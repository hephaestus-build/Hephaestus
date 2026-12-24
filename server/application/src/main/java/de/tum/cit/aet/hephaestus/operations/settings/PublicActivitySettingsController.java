package de.tum.cit.aet.hephaestus.operations.settings;

import de.tum.cit.aet.hephaestus.accounts.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnServerRole
@RequestMapping("/admin/settings/public-activity")
@RequireInstanceAdmin
@RequiredArgsConstructor
public class PublicActivitySettingsController {
    private final PublicActivityPolicyService policy;

    /** The policy with the revision that a change must name in {@code If-Match}. */
    public record PublicActivityPolicyDTO(
            @NonNull @NotNull Boolean allowed, @NonNull String etag) {
        static PublicActivityPolicyDTO of(PublicActivityPolicyService.State state) {
            return new PublicActivityPolicyDTO(
                    state.allowed(), EntityTagPrecondition.format(Long.toString(state.revision())));
        }
    }

    public record UpdatePublicActivityPolicyDTO(
            @NonNull @NotNull Boolean allowed) {}

    @GetMapping
    @Operation(operationId = "getPublicActivityPolicy", summary = "Get the instance public activity policy")
    public ResponseEntity<PublicActivityPolicyDTO> get() {
        return response(policy.state());
    }

    @PutMapping
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "PUBLIC_ACTIVITY_CHANGED")
    @Operation(operationId = "updatePublicActivityPolicy", summary = "Allow or stop public activity pages")
    @ApiResponse(
            responseCode = "200",
            description = "Policy saved",
            content = @Content(schema = @Schema(implementation = PublicActivityPolicyDTO.class)))
    @ApiResponse(
            responseCode = "412",
            description = "The instance settings changed after the policy was loaded",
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
    public ResponseEntity<PublicActivityPolicyDTO> update(
            @Parameter(description = "The ETag of the policy that the change starts from")
                    @RequestHeader(name = HttpHeaders.IF_MATCH, required = false)
                    @Nullable
                    String ifMatch,
            @Valid @RequestBody UpdatePublicActivityPolicyDTO body) {
        return response(policy.update(body.allowed(), ifMatch == null ? null : EntityTagPrecondition.parse(ifMatch)));
    }

    private static ResponseEntity<PublicActivityPolicyDTO> response(PublicActivityPolicyService.State state) {
        var body = PublicActivityPolicyDTO.of(state);
        return ResponseEntity.ok().eTag(body.etag()).body(body);
    }
}
