package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.counts.PeopleCount;
import de.tum.cit.aet.hephaestus.reviews.spi.MentoringParticipants.Active;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "overview", propagate = false)
public record MentoringActivityDTO(
        @NonNull Instant asOf,
        @NonNull Long turns,
        @NonNull List<Active> active,
        @NonNull List<RunDay> days,
        @Nullable Integer turnLimit,

        @Schema(
                description =
                        "Distinct known participants in the period. Some historical runs have no recorded participant.")
        @NonNull
        @PeopleCount(exactBecause = "Workspace admins can see who uses the Mentor (ADR 0202).")
        Long knownParticipants,

        @Nullable Calibration calibration,
        @NonNull List<TestDay> testDays) {
    @NamedInterface(name = "overview", propagate = false)
    @Schema(
            name = "WorkspaceTestDayDTO",
            description = "Practice tests by request date, including tests without a run.")
    public record TestDay(
            @Schema(description = "Start of the UTC day or requested hour. Board activity stays at UTC midnight.")
            @NonNull
            Instant day,

            @NonNull Long amount,
            @NonNull Long queued,
            @NonNull Long running,
            @NonNull Long complete,
            @NonNull Long failed,
            @NonNull Long cancelled,
            @NonNull Long partial) {}

    @NamedInterface(name = "overview", propagate = false)
    @Schema(
            name = "WorkspacePracticeTestsDTO",
            description =
                    "Practice tests requested in the period, including those that have not started. Each saved case counts once. A comparison tests two versions.")
    public record Calibration(
            @NonNull Long practices,
            @NonNull Long versions,
            @NonNull Long savedCases,
            @NonNull Long comparisons,
            @NonNull Long queued,
            @NonNull Long running,
            @NonNull Long complete,
            @NonNull Long partial,
            @NonNull Long failed,
            @NonNull Long cancelled) {}

    @NamedInterface(name = "overview", propagate = false)
    @Schema(name = "WorkspaceRunDayDTO")
    public record RunDay(
            @Schema(description = "Start of the UTC day or requested hour. Board activity stays at UTC midnight.")
            @NonNull
            Instant day,

            @NonNull String operation,
            @Nullable String outcome,
            @NonNull String state,
            @NonNull Long amount,
            @NonNull Long retried,
            @Nullable Double waiting,
            @Nullable Double elapsed,

            @Schema(
                    description =
                            "Sum of seconds from creation to completion for completed runs, including the initial wait.")
            @Nullable
            Double completionSeconds) {}
}
