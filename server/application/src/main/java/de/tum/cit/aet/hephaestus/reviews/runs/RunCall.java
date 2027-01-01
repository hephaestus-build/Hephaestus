package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewCostDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.step.ReviewStepKind;
import de.tum.cit.aet.hephaestus.reviews.runs.step.ReviewStepView.State;
import de.tum.cit.aet.hephaestus.reviews.runs.trace.dto.ReviewCallDTO;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** A provider attempt. Only the recorded parent step can open a trace. */
record RunCall(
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

    ReviewCallDTO row(ReviewCallDTO.ContentState content) {
        State state = ended == null ? State.RUNNING : "usable".equals(end) ? State.SUCCEEDED : State.FAILED;
        return new ReviewCallDTO(
                id,
                key,
                null,
                attempt,
                ReviewStepKind.AGENT,
                List.of(),
                node,
                node,
                state,
                null,
                model,
                null,
                asked,
                dispatched,
                ended,
                dispatched == null ? 0L : 1L,
                input,
                cached,
                output,
                new ReviewCostDTO(cost == null ? null : cost.toPlainString(), cost != null, false),
                null,
                null,
                content);
    }
}
