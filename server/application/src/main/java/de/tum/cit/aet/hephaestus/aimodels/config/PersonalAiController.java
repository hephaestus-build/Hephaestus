package de.tum.cit.aet.hephaestus.aimodels.config;

import de.tum.cit.aet.hephaestus.accounts.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.PersonalAiScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalModelAdmission;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The signed-in person's personal AI conversations: whether they can start one, and the confirmation that their AI
 * choice also covers them. Each answer is the readiness after the request, which the same rules as admission decide.
 */
@RestController
@ConditionalOnServerRole
@RequestMapping("/user/personal-ai")
@Tag(name = "Account")
@PreAuthorize("isAuthenticated()")
@WorkspaceAgnostic("Personal conversations belong to the authenticated account and have no workspace")
@RequiredArgsConstructor
public class PersonalAiController {
    private final PersonalModelAdmission admission;
    private final PersonalAiScope scope;
    private final PersonalAiScopeConfirmation confirmation;

    /**
     * @param aiChoice the AI choice that the screen showed beside the confirmation
     * @param textVersion the version of the text that the screen showed; a page of an older release sends none
     */
    public record PersonalAiScopeRequestDTO(
            @NonNull @NotNull AiChoice aiChoice,

            @Schema(description = "The version of the confirmation text that you saw") @Nullable
            Integer textVersion) {}

    @GetMapping
    @Operation(summary = "Get whether you can start a personal AI conversation", operationId = "getPersonalAiReadiness")
    @ApiResponse(
            responseCode = "200",
            description = "Your readiness",
            content = @Content(schema = @Schema(implementation = PersonalAiReadinessDTO.class)))
    @ApiResponse(
            responseCode = "403",
            description = "Your account is not active, or a processing restriction stops its data",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public PersonalAiReadinessDTO getPersonalAiReadiness() {
        return readiness(PersonAct.fromPrincipal().requireSelf());
    }

    @PutMapping("/scope")
    @Operation(
            summary = "Confirm that your AI choice also covers personal AI conversations",
            description = "Confirms the AI choice that you saw. Records nothing when you chose no AI. A confirmed scope"
                    + " stays as it is. A new AI choice clears it.",
            operationId = "confirmPersonalAiScope")
    @ApiResponse(
            responseCode = "200",
            description = "Your readiness after the confirmation",
            content = @Content(schema = @Schema(implementation = PersonalAiReadinessDTO.class)))
    @ApiResponse(
            responseCode = "403",
            description =
                    "Your account is not active, or a processing restriction stops its data. Nothing was recorded.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description =
                    "Your AI choice or the text that you confirm changed since you saw it (changed-since-shown). Nothing was"
                            + " recorded.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public PersonalAiReadinessDTO confirmPersonalAiScope(@Valid @RequestBody PersonalAiScopeRequestDTO request) {
        return confirmation.confirm(PersonAct.fromPrincipal().requireSelf(), request.aiChoice(), request.textVersion());
    }

    @DeleteMapping("/scope")
    @RecentSignInExempt(reason = "withdraws a consent, which a confirmation restores; removes nothing for good")
    @Operation(
            summary = "Withdraw the confirmation that your AI choice covers personal AI conversations",
            operationId = "withdrawPersonalAiScope")
    @ApiResponse(
            responseCode = "200",
            description = "Your readiness after the withdrawal",
            content = @Content(schema = @Schema(implementation = PersonalAiReadinessDTO.class)))
    @ApiResponse(
            responseCode = "403",
            description = "Your account is not active, or a processing restriction stops its data. The withdrawal still"
                    + " holds.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public PersonalAiReadinessDTO withdrawPersonalAiScope() {
        long accountId = PersonAct.fromPrincipal().requireSelf();
        scope.withdrawAiPersonalScope(accountId);
        return readiness(accountId);
    }

    private PersonalAiReadinessDTO readiness(long accountId) {
        return PersonalAiReadinessDTO.from(admission.status(accountId));
    }
}
