package de.tum.cit.aet.hephaestus.reviews.workflows.spi;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record WorkflowFacts(
        @NotNull List<@NotNull @Valid Read> read,
        @NotNull Agents agents,
        @NotNull List<@NotNull String> notCaptured,
        @Nullable String model) {
    public record Read(
            @NotNull String source,
            long read,
            long of,
            @Nullable List<@NotNull String> missed) {}

    public record Agents(long asked, long failed) {}

    public static WorkflowFacts empty() {
        return new WorkflowFacts(List.of(), new Agents(0, 0), List.of(), null);
    }
}
