package de.tum.cit.aet.hephaestus.evaluation.runs.dto;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.evaluation.runs.TestReading;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** Requests and views shared by the workspace and MCP. The owner always comes from the caller. */
public final class CalibrationDTO {
    private CalibrationDTO() {}

    private static final String KEY = "[a-z0-9][a-z0-9-]{0,63}";
    private static final String ID = "[1-9][0-9]{0,17}";

    public record WorkflowSummaryDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) String key,
            @Schema(requiredMode = RequiredMode.REQUIRED) String name,
            @Nullable String active,
            @Nullable String draft) {}

    public record WorkflowSelectionDTO(
            @NotNull @Pattern(regexp = KEY) String workflow,
            @Nullable @Pattern(regexp = ID) String version) {}

    public record EditDTO(
            @NotNull @Pattern(regexp = KEY) String workflow,
            @Nullable @Pattern(regexp = ID) String expectedVersion,
            @NotNull @PositiveOrZero Long draftRevision,

            @NotNull @Pattern(regexp = "write|replace|restore")
            String op,

            @Nullable @Size(max = 2) Map<String, String> files,
            @Nullable @Size(max = 256) String path,
            @Nullable @Size(max = 65536) String find,
            @Nullable @Size(max = 262144) String replacement,
            @Nullable @Pattern(regexp = ID) String version,
            @NotNull @Size(max = 512) Map<String, String> practices) {}

    public record CaseDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) @NotNull
            UUID id,

            @Schema(requiredMode = RequiredMode.REQUIRED) @NotBlank @Size(max = 64)
            String expectationVersion) {}

    public record SettingDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) @NotNull @Pattern(regexp = KEY)
            String workflow,

            @Schema(requiredMode = RequiredMode.REQUIRED) @PositiveOrZero
            long revision,

            @Schema(requiredMode = RequiredMode.REQUIRED) @NotNull @Pattern(regexp = "manual|automatic")
            String mode,

            @Schema(requiredMode = RequiredMode.REQUIRED) @NotNull @Size(max = 32)
            List<@NotNull @Valid CaseDTO> cases,

            @Schema(requiredMode = RequiredMode.REQUIRED) boolean requireRepair,

            @Nullable @Positive @Digits(integer = 12, fraction = 6)
            BigDecimal maxCostUsd) {}

    public record AdoptDTO(
            @NotNull @Pattern(regexp = KEY) String workflow,
            @PositiveOrZero long expectedSetting,
            @Nullable @Pattern(regexp = ID) String expectedActive,
            @NotNull @Pattern(regexp = ID) String version,
            @NotNull @Size(max = 64) List<@NotNull UUID> runs,
            @NotNull @Size(max = 512) Map<String, String> practices) {}

    public record TryVersionDTO(
            @NotNull @Pattern(regexp = KEY) String workflow,
            @NotNull @Pattern(regexp = ID) String version,
            @NotNull UUID caseId,
            @NotNull @Pattern(regexp = ID) String practiceVersion,

            @NotNull @Pattern(regexp = "full|step|from|fault|probe")
            String mode,

            @Nullable UUID sourceRun,
            @Nullable @Size(max = 512) String path,
            @Nullable @Size(max = 262144) String source,
            @Nullable UUID conversationId,
            @NotNull UUID requestKey) {}

    public record ReportDTO(
            @NotNull UUID run, @Nullable @Size(max = 512) String path) {}

    public record OpenDTO(
            @NotNull @Pattern(regexp = KEY) String workflow,
            @Nullable UUID caseId,
            @Nullable UUID sourceRun,
            @NotNull UUID requestKey) {}

    public record WorkflowConversationRefDTO(@NotNull UUID conversationId) {}

    public record SteerDTO(
            @NotNull UUID conversationId,
            @NotBlank @Size(max = 16384) String text,
            @NotNull UUID requestKey) {}

    /** The contribution of one tool account in one role. Without it, an expectation is about the work. */
    public record AboutDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) @NotNull @Pattern(regexp = ID)
            String account,

            @Schema(requiredMode = RequiredMode.REQUIRED) @NotBlank @Size(max = 64)
            String role) {}

    /**
     * @param expected absent leaves the expectation open
     * @param revision the revision that the admin read, 0 if there was none
     */
    public record ExpectationRequestDTO(
            @NotNull @Pattern(regexp = ID) String practiceVersion,
            @Nullable @Valid AboutDTO about,
            @Nullable CheckOutcome expected,

            @NotNull @Size(max = 4000) @Pattern(regexp = "[^\\x00]*")
            String why,

            @PositiveOrZero long revision) {
        @Schema(hidden = true)
        @AssertTrue(message = "Give the reason for the expected answer.")
        public boolean isReasonGiven() {
            return expected == null || (why != null && !why.isBlank());
        }
    }

    /** @param decidedAtVersion the practice version whose criteria the admin read */
    public record ExpectationDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) String practice,
            @Schema(requiredMode = RequiredMode.REQUIRED) String decidedAtVersion,
            @Schema(requiredMode = RequiredMode.REQUIRED) int decidedAtVersionNumber,
            @Nullable AboutDTO about,
            @Nullable CheckOutcome expected,
            @Schema(requiredMode = RequiredMode.REQUIRED) String why,
            @Schema(requiredMode = RequiredMode.REQUIRED) long revision,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean changedByYou,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant changedAt) {}

    /** @param state saved, or conflict with the expectation that was saved first */
    public record ExpectationSavedDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) String state,
            @Nullable ExpectationDTO expectation) {}

    /** Saved work with what each practice must find on it. */
    public record TestCaseDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = RequiredMode.REQUIRED) String itemId,
            @Schema(requiredMode = RequiredMode.REQUIRED) ProviderReference reference,
            @Schema(requiredMode = RequiredMode.REQUIRED) String itemVersion,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant capturedAt,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant expiresAt,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<String> limitations,
            @Nullable String note,
            @Nullable Instant noteEditedAt,
            @Nullable String noteWithheldReason,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<ExpectationDTO> expectations) {}

    public record RunTestsDTO(
            @NotNull @Pattern(regexp = KEY) String workflow,
            @NotNull @Pattern(regexp = ID) String version,
            @Nullable @Pattern(regexp = ID) String compareWith,
            @NotNull @Size(max = 32) List<@NotNull UUID> cases,
            @Nullable @Valid TestItemDTO item,
            @NotNull UUID requestKey) {
        @AssertTrue(message = "Choose one work item or one or more test cases.")
        @Schema(hidden = true)
        public boolean isOneSource() {
            return cases != null && (item == null ? !cases.isEmpty() : cases.isEmpty());
        }
    }

    public record TestEstimateDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) int tests,
            @Nullable BigDecimal costUsd,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<TestRefusalDTO> refused) {}

    public record ItemTestDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) String version,
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID review) {}

    public record TestReportRequestDTO(
            @NotNull @Pattern(regexp = KEY) String workflow,
            @NotNull @Pattern(regexp = ID) String version,
            @Nullable @Pattern(regexp = ID) String compareWith,
            @NotNull @Size(max = 64) List<@NotNull UUID> cases) {}

    /** The newest full test of one workflow version on one case and practice. */
    public record TestSideDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID review,
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID run,
            @Schema(requiredMode = RequiredMode.REQUIRED) String state,
            @Nullable String outcome,
            @Nullable String summary,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<String> limits,
            @Nullable BigDecimal costUsd,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant startedAt) {}

    /**
     * @param about the target of the check, absent for the work
     * @param expectation the expectation that the target is read against, absent when the case has none for it
     */
    public record TestRowDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID caseId,
            @Schema(requiredMode = RequiredMode.REQUIRED) String practice,
            @Schema(requiredMode = RequiredMode.REQUIRED) String practiceVersion,
            @Nullable AboutDTO about,
            @Nullable ExpectationDTO expectation,
            @Nullable TestSideDTO comparison,
            @Nullable TestSideDTO tested,
            @Schema(requiredMode = RequiredMode.REQUIRED) TestReading reading) {}

    /** A test that did not start, with the reason to show. */
    public record TestRefusalDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID caseId,
            @Schema(requiredMode = RequiredMode.REQUIRED) String practice,
            @Schema(requiredMode = RequiredMode.REQUIRED) String version,
            @Schema(requiredMode = RequiredMode.REQUIRED) String reason) {}

    /** @param compareWith the optional second version of this Workflow */
    public record TestReportDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) String workflow,
            @Schema(requiredMode = RequiredMode.REQUIRED) String version,
            @Nullable String compareWith,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<ItemTestDTO> itemTests,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<TestRowDTO> rows,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<TestRefusalDTO> refused) {}

    public record VersionDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) String id,
            @Schema(requiredMode = RequiredMode.REQUIRED) int version,
            @Schema(requiredMode = RequiredMode.REQUIRED) String digest,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean runnable,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant createdAt) {}

    public record AdoptionDTO(
            @Nullable String from,
            @Schema(requiredMode = RequiredMode.REQUIRED) String to,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant at,
            @Schema(requiredMode = RequiredMode.REQUIRED) String actor,
            @Schema(requiredMode = RequiredMode.REQUIRED) SettingDTO setting,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<UUID> runs,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<String> limits) {}

    public record WorkflowViewDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) String workflow,
            @Schema(requiredMode = RequiredMode.REQUIRED) String state,
            @Nullable String active,
            @Nullable String draft,
            @Schema(requiredMode = RequiredMode.REQUIRED) long draftRevision,
            @Nullable String version,
            @Schema(requiredMode = RequiredMode.REQUIRED) Map<String, String> files,
            @Schema(requiredMode = RequiredMode.REQUIRED) Map<String, String> practices,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<VersionDTO> versions,
            @Schema(requiredMode = RequiredMode.REQUIRED) SettingDTO setting,
            @Nullable String paused,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<AdoptionDTO> history,
            @Nullable JsonNode graph) {}

    public record StepDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) String path,
            @Schema(requiredMode = RequiredMode.REQUIRED) String state,
            @Schema(requiredMode = RequiredMode.REQUIRED) int attempt,
            @Nullable String detail) {}

    public record PairDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) String target,
            @Nullable String before,
            @Nullable String after,
            @Nullable String beforeSummary,
            @Nullable String afterSummary) {}

    public record TrialViewDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID review,
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID run,
            @Schema(requiredMode = RequiredMode.REQUIRED) String state,
            @Schema(requiredMode = RequiredMode.REQUIRED) String mode,
            @Schema(requiredMode = RequiredMode.REQUIRED) String version,
            @Nullable UUID sourceRun,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<StepDTO> steps,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<String> outcomes,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<String> gains,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<String> regressions,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<String> limits,
            @Nullable BigDecimal costUsd,
            @Schema(requiredMode = RequiredMode.REQUIRED) String finding,
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID caseId,
            @Nullable String expected,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<PairDTO> pairs,
            @Schema(requiredMode = RequiredMode.REQUIRED) String practiceVersion) {}

    public record MessageDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) long position,
            @Schema(requiredMode = RequiredMode.REQUIRED) String role,
            @Schema(requiredMode = RequiredMode.REQUIRED) String text,
            @Schema(requiredMode = RequiredMode.REQUIRED) String state,
            @Nullable UUID stoppedRun,
            @Nullable UUID newRun) {}

    public record WorkflowConversationViewDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID conversationId,
            @Schema(requiredMode = RequiredMode.REQUIRED) String workflow,
            @Nullable UUID caseId,
            @Nullable UUID sourceRun,
            @Schema(requiredMode = RequiredMode.REQUIRED) String state,
            @Schema(requiredMode = RequiredMode.REQUIRED) long position,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<MessageDTO> messages) {}
}
