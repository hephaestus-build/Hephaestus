package de.tum.cit.aet.hephaestus.organizations.membership.onboarding;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in account's AI choice, which holds in every workspace it is a member of. */
@RestController
@ConditionalOnServerRole
@RequestMapping("/user/ai-choice")
@Tag(name = "Account")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class AccountAiChoiceController {
    private final WorkspaceOnboardingService service;

    /**
     * @param wordingVersion the version of the wording that the screen showed with the choice. A page from before this
     *     field sends none, and its choice counts too: a person can always answer No AI.
     */
    public record AccountAiChoiceRequestDTO(
            @NonNull @NotNull AiChoice choice,

            @Nullable @Pattern(regexp = AiChoice.WORDING_VERSION)
            String wordingVersion) {}

    @GetMapping
    @Operation(summary = "Get your AI choice", operationId = "getAccountAiChoice")
    public AccountAiChoiceDTO getAccountAiChoice() {
        return service.accountChoice(CurrentAccount.requireId());
    }

    @PutMapping
    @Operation(summary = "Change your AI choice for every workspace you are in", operationId = "updateAccountAiChoice")
    @ApiResponse(
            responseCode = "200",
            description = "The choice is saved",
            content = @Content(schema = @Schema(implementation = AccountAiChoiceDTO.class)))
    @ApiResponse(
            responseCode = "503",
            description = "The choice is saved and its recovery record is pending (journal-pending)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public AccountAiChoiceDTO updateAccountAiChoice(@Valid @RequestBody AccountAiChoiceRequestDTO request) {
        return service.chooseForAccount(CurrentAccount.requireId(), request.choice(), request.wordingVersion());
    }
}
