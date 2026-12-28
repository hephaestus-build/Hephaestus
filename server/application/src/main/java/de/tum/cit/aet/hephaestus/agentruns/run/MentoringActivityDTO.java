package de.tum.cit.aet.hephaestus.agentruns.run;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "runs", propagate = false)
public record MentoringActivityDTO(
        @NonNull Instant asOf, @NonNull Long turns, @NonNull List<Active> active) {
    @NamedInterface(name = "runs", propagate = false)
    @Schema(name = "ActiveMentoringDTO")
    public record Active(
            @NonNull String operation,
            @NonNull String state,
            @NonNull Long count,
            @NonNull Instant since,
            @Nullable String hold) {}
}
