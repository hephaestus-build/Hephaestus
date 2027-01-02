package de.tum.cit.aet.hephaestus.ai.models.config;

import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequireOrganizationAdmin;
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
import lombok.RequiredArgsConstructor;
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

/** Organization management of the models and budgets behind questions that people ask outside a workspace. */
@RestController
@RequestMapping("/admin/llm/personal")
@Tag(name = "Organization AI", description = "Personal models and budgets for this organization")
@RecentSignInExempt(reason = "Sets personal budgets without granting access or storing credentials.")
@RequireOrganizationAdmin
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PersonalAiSettingsController {
    private final PersonalAiSettingsService settings;

    @GetMapping
    @Operation(
            summary = "Get the models and budgets of personal conversations",
            operationId = "adminGetPersonalAiSettings")
    public ResponseEntity<PersonalAiSettingsDTO> get() {
        return response(settings.get());
    }

    @PutMapping
    @Operation(
            summary = "Replace the models and budgets of personal conversations",
            description = "Without a model or with a budget missing, personal conversations are off.",
            operationId = "adminUpdatePersonalAiSettings")
    @ApiResponse(
            responseCode = "200",
            description = "The settings after the change",
            content = @Content(schema = @Schema(implementation = PersonalAiSettingsDTO.class)))
    @ApiResponse(
            responseCode = "409",
            description = "A newly chosen model belongs to another tier (declaredTier), cannot answer (reason), or no"
                    + " longer exists. Nothing was changed.",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "412",
            description = "The settings changed after they were loaded. Nothing was changed.",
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
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "LLM_SETTINGS_CHANGED")
    public ResponseEntity<PersonalAiSettingsDTO> update(
            @Parameter(description = "The ETag of the settings that the change starts from")
                    @RequestHeader(name = HttpHeaders.IF_MATCH, required = false)
                    @Nullable
                    String ifMatch,
            @Valid @RequestBody UpdatePersonalAiSettingsRequestDTO request) {
        return response(settings.update(request, ifMatch == null ? null : EntityTagPrecondition.parse(ifMatch)));
    }

    private static ResponseEntity<PersonalAiSettingsDTO> response(PersonalAiSettingsDTO body) {
        return ResponseEntity.ok().eTag(body.etag()).body(body);
    }
}
