package de.tum.cit.aet.hephaestus.mentor.checkin;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnServerRole
@RequiredArgsConstructor
@Validated
@RequestMapping("/user/first-agreement")
@Tag(name = "Account")
@PreAuthorize("isAuthenticated()")
@WorkspaceAgnostic("The first agreement belongs to the authenticated account")
public class FirstAgreementController {
    private final FirstAgreements firstAgreements;

    @GetMapping
    @Operation(summary = "Read whether you answered the choices", operationId = "getFirstAgreement")
    public FirstAgreementDTO read() {
        return firstAgreements.read(PersonAct.fromPrincipal());
    }

    @PutMapping
    @Operation(
            summary = "Save or decline the choices",
            description = "Writes every accepted item and the answer in one transaction. The conversation then stops"
                    + " offering the choices.",
            operationId = "answerFirstAgreement")
    public FirstAgreementAnswerDTO answer(@Valid @RequestBody AnswerFirstAgreementRequestDTO request) {
        return firstAgreements.answer(PersonAct.fromPrincipal(), request);
    }
}
