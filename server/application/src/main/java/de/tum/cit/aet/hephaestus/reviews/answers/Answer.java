package de.tum.cit.aet.hephaestus.reviews.answers;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;

public final class Answer {
    private Answer() {}

    public record Evidence(
            @NotBlank String path,
            @Positive @Nullable Integer line,
            @NotBlank String quote,
            @Nullable Boolean removed) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Place(
            String path,
            int line,
            int endLine,
            String quote,
            String source,
            @Nullable Boolean removed,
            @Nullable String label,
            boolean added) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CheckedEvidence(
            @Nullable Place place, @Nullable String refused) {}

    public record EvidenceRequest(
            @NotBlank String practice, @NotNull List<@NotNull @Valid Evidence> values) {}

    public enum Read {
        WHOLE,
        PART,
        LISTED
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SourceRead(
            @NotNull Read state,
            @Nullable String leftOut,
            @Nullable List<@NotNull String> gaps,
            @Nullable List<@NotNull String> searched) {
        List<String> patterns() {
            return searched == null ? List.of() : searched;
        }
    }

    public record Check(
            @NotBlank String practice,
            @NotNull @Valid Result result,
            @NotNull List<@NotNull String> searched) {}

    public record End(
            @Valid @Nullable Result result,
            @Nullable Map<String, @NotNull @Valid SourceRead> read,
            @Valid @Nullable Failure failure) {
        public End {
            read = read == null ? null : Collections.unmodifiableMap(new TreeMap<>(read));
        }
    }

    public enum FailureReason {
        NOT_CAPTURED,
        NOT_READ,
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

    public record Open(@NotBlank String question, @NotBlank String settledBy) {}

    public record Problem(
            @NotBlank String what,
            @Nullable String why,
            @NotNull Severity severity,
            @NotNull List<@NotNull @Valid Evidence> evidence,
            @Nullable String missing) {}
}
