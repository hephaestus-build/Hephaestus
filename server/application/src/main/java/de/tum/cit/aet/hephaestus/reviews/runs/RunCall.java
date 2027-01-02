package de.tum.cit.aet.hephaestus.reviews.runs;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** A provider attempt. Only the recorded parent step can open a trace. */
@NamedInterface(name = "run-records", propagate = false)
public record RunCall(
        UUID id,
        UUID run,
        String key,
        int attempt,
        Instant asked,
        @Nullable Instant dispatched,
        @Nullable Instant ended,
        @Nullable String end,
        @Nullable String model,
        @Nullable BigDecimal cost,
        long input,
        long cached,
        long output,
        @Nullable String node,
        @Nullable String detail) {

    @NamedInterface(name = "run-records", propagate = false)
    public enum Content {
        KEPT,
        DELETED,
        HIDDEN
    }

    @NamedInterface(name = "run-records", propagate = false)
    public record Read(RunCall call, Content contentState) {}

    Read read(boolean available) {
        if (available) return new Read(this, detail == null ? Content.DELETED : Content.KEPT);
        return new Read(
                new RunCall(
                        id,
                        run,
                        key,
                        attempt,
                        asked,
                        dispatched,
                        ended,
                        end,
                        model,
                        cost,
                        input,
                        cached,
                        output,
                        node,
                        null),
                Content.HIDDEN);
    }
}
