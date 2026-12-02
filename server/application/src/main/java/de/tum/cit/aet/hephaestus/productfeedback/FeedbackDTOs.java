package de.tum.cit.aet.hephaestus.productfeedback;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

final class FeedbackDTOs {
    private FeedbackDTOs() {}

    /** Who produced a record, as an administrator sees it; absent once the account is erased. */
    record FeedbackAccountRefDTO(
            @NonNull Long id,
            @NonNull String displayName,
            @Nullable String email) {}

    /** The workspace a record was submitted from; absent for instance-level submissions. */
    record FeedbackWorkspaceRefDTO(
            @NonNull Long id, @NonNull String slug, @NonNull String displayName) {}

    @Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    record FeedbackRequestDTO(
            @NotNull ProductFeedback.@NonNull Kind kind,
            @NotBlank @Size(max = 5000) @NonNull String message,

            /* The page as its route template, such as /w/$workspaceSlug/activity: no query, no address. */
            @Size(max = 500) @Pattern(regexp = "/|(/(?:[a-z0-9][a-z0-9-]*|\\$[A-Za-z]*))+") @Nullable
            String pagePath,

            /* The composer's box: may this report become a public issue? Null keeps the remembered choice, and
            without one the report stays private. */
            @Nullable Boolean share) {
        @JsonAnySetter
        void rejectUnknownField(String field, @Nullable JsonNode value) {
            throw new IllegalArgumentException("The product feedback request contains an unknown field.");
        }
    }

    record FeedbackTriageDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean resolved) {}

    enum FeedbackFilter {
        /** Waits for an admin: saved here, stopped, or never filed. */
        OPEN,
        /** On its way: drafting, held, queued or filing. */
        IN_FLIGHT,
        /** An open issue on GitHub. */
        ON_GITHUB,
        /** Marked resolved here, or its issue closed. */
        RESOLVED,
        ALL
    }

    record FeedbackItemDTO(
            @NonNull UUID id,
            @Nullable FeedbackAccountRefDTO account,
            @Nullable FeedbackWorkspaceRefDTO workspace,
            ProductFeedback.@NonNull Kind kind,
            @NonNull String message,
            @Nullable String pagePath,
            @Nullable String appVersion,
            @NonNull Instant createdAt,
            @Nullable Instant resolvedAt,
            @Nullable FeedbackAccountRefDTO resolvedBy,

            /* The report waits here only, and a private repository can take it now. */
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean canFile,

            /* Its author was not told about the model, so it moves as written and no model reads it. */
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean savedBeforeDisclosure,

            /* Everything below comes from the same states as the reporter's view. */
            FilingDTOs.@NonNull ReportState state,
            FilingDTOs.@NonNull ReportRoute route,
            @Nullable String reason,

            /* The reporter's choice: may this report become a public issue? A check can still keep it private. */
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean allowPublic,

            @Nullable Instant filedAfter,
            @Nullable String draftTitle,
            @Nullable String draftDescription,
            @Nullable Instant draftingSince,
            @Nullable Instant draftDeadline,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean waitingForModel,
            @Nullable String issueUrl,
            @Nullable Long issueNumber,
            @Nullable String issueClosedAs,
            @Nullable String issueTitle,
            @Nullable String issueText,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean canTriage) {}
}
