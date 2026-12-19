package de.tum.cit.aet.hephaestus.aimodels.agent.config;

import de.tum.cit.aet.hephaestus.core.AuditLedger;
import de.tum.cit.aet.hephaestus.core.Audited;
import de.tum.cit.aet.hephaestus.core.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.core.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Instance-admin management of the models and budgets behind questions that people ask outside a workspace. */
@RestController
@RequestMapping("/admin/llm/personal")
@Tag(name = "Admin LLM", description = "Instance-admin LLM connection and settings management")
@RecentSignInExempt(reason = "sets instance LLM defaults; grants no access and stores no credential")
@RequireInstanceAdmin
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PersonalAiSettingsController {
    private final PersonalAiSettingsService settings;

    @GetMapping
    @Operation(
            summary = "Get the models and budgets of personal conversations",
            operationId = "adminGetPersonalAiSettings")
    public PersonalAiSettingsDTO get() {
        return settings.get();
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
            description = "A newly chosen model is declared as another tier, or cannot answer (problem). Nothing was"
                    + " changed.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "LLM_SETTINGS_CHANGED")
    public PersonalAiSettingsDTO update(@Valid @RequestBody UpdatePersonalAiSettingsRequestDTO request) {
        return settings.update(request);
    }
}
