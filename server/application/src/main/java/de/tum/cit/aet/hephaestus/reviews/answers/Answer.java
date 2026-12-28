package de.tum.cit.aet.hephaestus.reviews.answers;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.jakarta.validation.constraints.NotEmpty;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowFacts;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.util.List;
import org.jspecify.annotations.Nullable;

public final class Answer {
    private Answer() {}

    public record Evidence(
            @NotBlank String path,
            @Positive @Nullable Integer line,
            @NotBlank String quote,
            @Nullable String call) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Place(
            String path,
            int line,
            int endLine,
            String quote,
            String source,
            @Nullable String change,
            @Nullable String by,
            @Nullable String call,
            @Nullable String label) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CheckedEvidence(
            @Nullable Place place, @Nullable String refused) {}

    public record EvidenceRequest(
            @NotBlank String call, @NotNull List<@NotNull @Valid Evidence> values) {}

    public record End(
            @Nullable List<@NotNull @Valid Result> results,
            @Nullable @Valid WorkflowFacts facts,
            @Nullable @Valid Failure failure) {}

    public enum FailureReason {
        NOT_CAPTURED,
        NO_ACCESS,
        MODEL_FAILED,
        TIME,
        BUDGET,
        LIMIT,
        WORKFLOW_FAILED
    }

    public record Failure(
            @NotNull FailureReason reason,
            @NotBlank String message,
            @Nullable String at) {}

    public record Result(
            @NotBlank String practice,
            @Nullable String person,
            @NotNull ResultOutcome outcome,
            @NotBlank String reason,
            @Nullable List<@NotNull @Valid Evidence> evidence,
            @Nullable List<@NotNull @Valid Problem> problems,
            @Valid @Nullable Example example,
            @Nullable List<@NotNull @Valid Open> open) {
        List<Evidence> citations() {
            return evidence == null ? List.of() : evidence;
        }

        List<Problem> findings() {
            return problems == null ? List.of() : problems;
        }

        List<Open> questions() {
            return open == null ? List.of() : open;
        }
    }

    public record Example(
            @NotNull @Valid Evidence evidence, @NotBlank String note) {}

    public record Open(@NotBlank String question, @Nullable String settledBy) {}

    public record Problem(
            @NotBlank String what,
            @Nullable String why,
            @NotNull Severity severity,
            @NotEmpty List<@NotNull @Valid Evidence> evidence,
            @Nullable String missing) {}
}
