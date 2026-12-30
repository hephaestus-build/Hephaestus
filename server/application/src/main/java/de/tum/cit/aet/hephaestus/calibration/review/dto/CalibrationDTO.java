package de.tum.cit.aet.hephaestus.calibration.review.dto;

import jakarta.validation.Valid;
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
            String key,
            String name,
            @Nullable String active,
            @Nullable String draft) {}

    public record WorkflowDTO(
            @NotNull @Pattern(regexp = KEY) String workflow,
            @Nullable @Pattern(regexp = ID) String version) {}

    public record EditDTO(
            @NotNull @Pattern(regexp = KEY) String workflow,
            @Nullable @Pattern(regexp = ID) String expectedVersion,
            @NotNull @PositiveOrZero Long draftRevision,

            @NotNull @Pattern(regexp = "write|replace|restore")
            String op,

            @Nullable @Size(max = 1) Map<String, String> files,
            @Nullable @Size(max = 256) String path,
            @Nullable @Size(max = 65536) String find,
            @Nullable @Size(max = 262144) String replacement,
            @Nullable @Pattern(regexp = ID) String version,
            @NotNull @Size(max = 512) Map<String, String> practices) {}

    public record CaseDTO(
            @NotNull UUID id, @NotBlank @Size(max = 64) String expectationVersion) {}

    public record SettingDTO(
            @NotNull @Pattern(regexp = KEY) String workflow,
            @PositiveOrZero long revision,
            @NotNull @Pattern(regexp = "manual|automatic") String mode,
            @NotNull @Size(max = 32) List<@NotNull @Valid CaseDTO> cases,
            boolean requireRepair,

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
            @Nullable UUID sessionId,
            @NotNull UUID requestKey) {}

    public record ReportDTO(
            @NotNull UUID run, @Nullable @Size(max = 512) String path) {}

    public record OpenDTO(
            @NotNull @Pattern(regexp = KEY) String workflow,
            @Nullable UUID caseId,
            @Nullable UUID sourceRun,
            @NotNull UUID requestKey) {}

    public record SessionDTO(@NotNull UUID sessionId) {}

    public record SteerDTO(
            @NotNull UUID sessionId,
            @NotBlank @Size(max = 16384) String text,
            @NotNull UUID requestKey) {}

    public record VersionDTO(String id, int version, String digest, boolean runnable, Instant createdAt) {}

    public record AdoptionDTO(
            @Nullable String from,
            String to,
            Instant at,
            String actor,
            SettingDTO setting,
            List<UUID> runs,
            List<String> limits) {}

    public record WorkflowViewDTO(
            String workflow,
            String state,
            @Nullable String active,
            @Nullable String draft,
            long draftRevision,
            @Nullable String version,
            Map<String, String> files,
            Map<String, String> practices,
            List<VersionDTO> versions,
            SettingDTO setting,
            @Nullable String paused,
            List<AdoptionDTO> history,
            @Nullable JsonNode graph) {}

    public record StepDTO(
            String path,
            String state,
            int attempt,
            @Nullable String detail) {}

    public record PairDTO(
            String target,
            @Nullable String before,
            @Nullable String after,
            @Nullable String beforeSummary,
            @Nullable String afterSummary) {}

    public record TrialViewDTO(
            UUID review,
            @Nullable UUID run,
            String state,
            String mode,
            String version,
            @Nullable UUID sourceRun,
            List<StepDTO> steps,
            List<String> outcomes,
            List<String> gains,
            List<String> regressions,
            List<String> limits,
            @Nullable BigDecimal costUsd,
            String finding,
            UUID caseId,
            @Nullable String expected,
            List<PairDTO> pairs,
            String practiceVersion) {}

    public record MessageDTO(
            long position,
            String role,
            String text,
            String state,
            @Nullable UUID stoppedRun,
            @Nullable UUID newRun) {}

    public record SessionViewDTO(
            UUID sessionId,
            String workflow,
            @Nullable UUID caseId,
            @Nullable UUID sourceRun,
            String state,
            long position,
            List<MessageDTO> messages) {}
}
