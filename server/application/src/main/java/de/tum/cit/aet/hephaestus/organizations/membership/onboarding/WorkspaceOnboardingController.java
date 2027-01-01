package de.tum.cit.aet.hephaestus.organizations.membership.onboarding;

import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireWorkspaceOwner;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

@WorkspaceScopedController
@TeamOnly
@ConditionalOnServerRole
@RequestMapping("/onboarding")
@RequiredArgsConstructor
public class WorkspaceOnboardingController {
    private final WorkspaceOnboardingService service;

    /**
     * @param wordingVersion the version of the wording that the screen showed with the choice. A page from before this
     *     field sends none, and its choice counts too: a person can always answer No AI.
     */
    public record AiChoiceRequestDTO(
            @NonNull @NotNull AiChoice choice,

            @Nullable @Pattern(regexp = AiChoice.WORDING_VERSION)
            String wordingVersion) {}

    public record GetStartedRequestDTO(@NonNull @NotNull Boolean hidden) {}

    @GetMapping("/me")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Get your first-visit setup and AI choice in this workspace")
    public WorkspaceOnboardingDTO getMemberOnboarding(WorkspaceContext context) {
        return service.state(context, CurrentAccount.requireId());
    }

    @PutMapping("/me/ai-choice")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Change your AI choice without changing workspace membership")
    @ApiResponse(
            responseCode = "200",
            description = "The choice is saved",
            content = @Content(schema = @Schema(implementation = WorkspaceOnboardingDTO.class)))
    @ApiResponse(
            responseCode = "503",
            description = "The choice is saved and its recovery record is pending (journal-pending)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public WorkspaceOnboardingDTO updateAiChoice(
            WorkspaceContext context, @Valid @RequestBody AiChoiceRequestDTO request) {
        return service.choose(context, CurrentAccount.requireId(), request.choice(), request.wordingVersion());
    }

    @PutMapping("/me/dismissal")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Skip first-visit setup for now without treating that as an AI choice")
    public WorkspaceOnboardingDTO dismissMemberOnboarding(WorkspaceContext context) {
        return service.dismiss(context, CurrentAccount.requireId());
    }

    @PutMapping("/me/get-started")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Hide or show Get started in this workspace, on each of your devices")
    public WorkspaceOnboardingDTO updateGetStarted(
            WorkspaceContext context, @Valid @RequestBody GetStartedRequestDTO request) {
        return service.setGetStartedHidden(context, CurrentAccount.requireId(), request.hidden());
    }

    // Readable by every workspace admin; changing the settings stays with owners.
    @GetMapping("/settings")
    @RequireAtLeastWorkspaceAdmin
    @Operation(summary = "Get this workspace's member-onboarding settings")
    public WorkspaceOnboardingSettingsDTO getMemberOnboardingSettings(WorkspaceContext context) {
        return service.settings(context);
    }

    @GetMapping("/settings/links")
    @RequireWorkspaceOwner
    @Operation(summary = "List workspace account links available for onboarding requirements")
    public List<WorkspaceOnboardingDTO.WorkspaceOnboardingLinkDTO> getMemberOnboardingLinkOptions(
            WorkspaceContext context) {
        return service.linkOptions(context, CurrentAccount.requireId());
    }

    @PutMapping("/settings")
    @RequireWorkspaceOwner
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_FEATURES")
    @Operation(summary = "Configure first-visit setup and required workspace account links")
    public WorkspaceOnboardingSettingsDTO updateMemberOnboardingSettings(
            WorkspaceContext context, @Valid @RequestBody WorkspaceOnboardingSettingsDTO request) {
        return service.configure(context, CurrentAccount.requireId(), request);
    }
}
