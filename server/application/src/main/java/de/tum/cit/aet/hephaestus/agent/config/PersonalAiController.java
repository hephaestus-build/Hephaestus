package de.tum.cit.aet.hephaestus.agent.config;

import de.tum.cit.aet.hephaestus.core.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.core.auth.spi.PersonalAiScope;
import de.tum.cit.aet.hephaestus.core.exception.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalModelAdmission;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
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
    private static final String UNAVAILABLE = "Your account cannot use personal AI conversations now.";

    private final PersonalModelAdmission admission;
    private final PersonalAiScope scope;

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
            description =
                    "Records nothing while you have no AI choice or chose no AI. A confirmed scope stays as it is."
                            + " A new AI choice clears it.",
            operationId = "confirmPersonalAiScope")
    @ApiResponse(
            responseCode = "200",
            description = "Your readiness after the confirmation",
            content = @Content(schema = @Schema(implementation = PersonalAiReadinessDTO.class)))
    @ApiResponse(
            responseCode = "403",
            description = "Your account is not active, or a processing restriction stops its data",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public PersonalAiReadinessDTO confirmPersonalAiScope() {
        long accountId = PersonAct.fromPrincipal().requireSelf();
        scope.confirmAiPersonalScope(accountId);
        return readiness(accountId);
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

    /**
     * Reads readiness in its own transaction, after the write committed: it holds the person-data fence before the
     * account row, and a write that already held the account row would take them in the other order.
     */
    private PersonalAiReadinessDTO readiness(long accountId) {
        return new PersonalAiReadinessDTO(
                switch (admission.status(accountId)) {
                    case PERSON_UNAVAILABLE -> throw new AccessForbiddenException(UNAVAILABLE);
                    case CHOOSE_AI -> PersonalAiReadiness.CHOOSE_AI;
                    case AI_OFF -> PersonalAiReadiness.AI_OFF;
                    case CONFIRM_SCOPE -> PersonalAiReadiness.CONFIRM_SCOPE;
                    case NOT_SET_UP -> PersonalAiReadiness.NOT_SET_UP;
                    case READY -> PersonalAiReadiness.READY;
                });
    }
}
