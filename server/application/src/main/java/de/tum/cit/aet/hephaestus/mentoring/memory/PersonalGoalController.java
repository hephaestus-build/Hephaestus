package de.tum.cit.aet.hephaestus.mentoring.memory;

import de.tum.cit.aet.hephaestus.accounts.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnServerRole
@RequiredArgsConstructor
@Validated
@RequestMapping("/user/personal-goal")
@Tag(name = "Account")
@PreAuthorize("isAuthenticated()")
@WorkspaceAgnostic("A personal goal belongs to the authenticated account")
public class PersonalGoalController {
    private final PersonalGoals goals;

    @GetMapping
    @Operation(summary = "Read your personal goal", operationId = "getPersonalGoal")
    public PersonalGoalDTO read() {
        return goals.read(owner());
    }

    @PutMapping
    @Operation(summary = "Save or edit your personal goal", operationId = "savePersonalGoal")
    @ApiResponse(
            responseCode = "200",
            description = "Goal saved",
            content = @Content(schema = @Schema(implementation = PersonalGoalDTO.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The person is not a member of the named workspace",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public PersonalGoalDTO save(@Valid @RequestBody SavePersonalGoalDTO request) {
        return goals.save(owner(), request.revision(), request.words(), request.workspaceSlug());
    }

    @DeleteMapping
    @Operation(summary = "Forget your personal goal", operationId = "forgetPersonalGoal")
    @ApiResponse(
            responseCode = "200",
            description = "Goal forgotten",
            content = @Content(schema = @Schema(implementation = PersonalGoalDTO.class)))
    @ApiResponse(
            responseCode = "403",
            description = "The caller has not signed in recently (problem type step-up-required)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "PERSON_DATA_ERASURE_REQUESTED")
    @RequiresRecentSignIn
    public PersonalGoalDTO forget(@RequestParam @PositiveOrZero long revision) {
        return goals.forget(owner(), revision);
    }

    private static PersonAct owner() {
        return PersonAct.fromPrincipal();
    }
}
