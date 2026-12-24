package de.tum.cit.aet.hephaestus.workspaces.onboarding;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.workspaces.spi.AiModelBrand;
import de.tum.cit.aet.hephaestus.workspaces.spi.AiRefusalReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.LlmConnectionPlatform;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * One member's view of setup in one workspace. {@code aiChoice} is the account's answer, the same in
 * every workspace; {@code aiOptions} says what this workspace has set up under each answer, which is
 * what differs between workspaces. {@code conversationRefusal} is this member's own answer from Hephaestus's admission.
 */
public record WorkspaceOnboardingDTO(
        @NonNull String workspaceName,
        @Schema(requiredMode = RequiredMode.REQUIRED) boolean enabled,
        @Schema(requiredMode = RequiredMode.REQUIRED) boolean needsSetup,

        @Schema(
                description = "Whether this member hid Get started in this workspace",
                requiredMode = RequiredMode.REQUIRED)
        boolean getStartedHidden,

        @Nullable AiChoice aiChoice,
        @NonNull List<WorkspaceAiOptionDTO> aiOptions,
        @NonNull List<WorkspaceOnboardingLinkDTO> links,

        @Schema(
                description = "Whether the workspace lacks an active GitHub or GitLab connection or a repository in"
                        + " review scope. Present only for workspace admins and owners.")
        @Nullable
        Boolean workspaceSetupOpen,

        @Schema(
                description =
                        "Why Hephaestus declines this member here, by the rule that admits each question; null when Hephaestus can answer")
        @Nullable
        AiRefusalReason conversationRefusal) {
    public record WorkspaceAiOptionDTO(
            @NonNull AiChoice choice,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean practiceReviewsReady,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean conversationReady,
            @NonNull List<WorkspaceAiModelDTO> models) {}

    /** A model this answer would use here. */
    public record WorkspaceAiModelDTO(
            @NonNull String name,
            @Nullable AiModelBrand brand,
            @Nullable LlmConnectionPlatform connectionPlatform,
            @NonNull DataHandlingTier dataHandlingTier) {}

    public record WorkspaceOnboardingLinkDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) long connectionId,
            @NonNull String displayName,
            @NonNull String providerType,
            @Nullable String registrationId,
            @Nullable String teamName,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean required,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean available,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean linked) {}
}
