package de.tum.cit.aet.hephaestus.operations.settings;

import com.fasterxml.jackson.annotation.JsonProperty;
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
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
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

/**
 * The instance admin's editor of who runs this server (ADR 0125 decision 10). Not part of the silent-mode controller,
 * whose exemption from a recent sign-in exists only for the emergency brake.
 */
@RestController
@ConditionalOnServerRole
@RequestMapping("/admin/settings/operator")
@Tag(name = "Instance Settings")
@RequireInstanceAdmin
@RequiredArgsConstructor
public class OperatorStatementAdminController {
    private final OperatorStatementService statements;

    /** The operator statement with the revision that a change must name in {@code If-Match}. */
    public record OperatorStatementSettingsDTO(
            @Nullable String name,
            @Nullable String statementUrl,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean notEmployer,

            @Nullable String supportResources,
            @NonNull String etag) {
        static OperatorStatementSettingsDTO from(InstanceSettings settings) {
            return new OperatorStatementSettingsDTO(
                    settings.getOperatorName(),
                    settings.getOperatorStatementUrl(),
                    settings.isOperatorNotEmployer(),
                    settings.getSupportResources(),
                    EntityTagPrecondition.format(Long.toString(settings.getVersion())));
        }
    }

    /**
     * The whole statement. Every key is required, also as null: a form that leaves one out is refused, and never clears
     * or keeps a value by accident. {@code notEmployer} is boxed for the same reason.
     */
    public record UpdateOperatorStatementRequestDTO(
            @JsonProperty(required = true)
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true)
            @Nullable
            @Size(max = 200)
            String name,

            @JsonProperty(required = true)
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true)
            @Nullable
            @Size(max = 2000)
            String statementUrl,

            @JsonProperty(required = true) @NonNull @NotNull Boolean notEmployer,

            @JsonProperty(required = true)
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true)
            @Nullable
            @Size(max = 4000)
            String supportResources) {}

    @GetMapping
    @Operation(operationId = "adminGetOperatorStatement", summary = "Get who runs this server, to edit it")
    public ResponseEntity<OperatorStatementSettingsDTO> get() {
        return response(statements.current());
    }

    @PutMapping
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "OPERATOR_STATEMENT_CHANGED")
    @Operation(operationId = "adminUpdateOperatorStatement", summary = "Change who runs this server")
    @ApiResponse(
            responseCode = "200",
            description = "Statement saved",
            content = @Content(schema = @Schema(implementation = OperatorStatementSettingsDTO.class)))
    @ApiResponse(
            responseCode = "412",
            description = "The statement changed after it was loaded",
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
    public ResponseEntity<OperatorStatementSettingsDTO> update(
            @Parameter(description = "The ETag of the statement that the change starts from")
                    @RequestHeader(name = HttpHeaders.IF_MATCH, required = false)
                    @Nullable
                    String ifMatch,
            @Valid @RequestBody UpdateOperatorStatementRequestDTO body) {
        return response(statements.update(
                new OperatorStatementService.Change(
                        body.name(), body.statementUrl(), body.notEmployer(), body.supportResources()),
                ifMatch == null ? null : EntityTagPrecondition.parse(ifMatch)));
    }

    private static ResponseEntity<OperatorStatementSettingsDTO> response(InstanceSettings settings) {
        var body = OperatorStatementSettingsDTO.from(settings);
        return ResponseEntity.ok().eTag(body.etag()).body(body);
    }
}
