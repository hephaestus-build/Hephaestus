package de.tum.cit.aet.hephaestus.agentruns.run.model;

import java.math.BigDecimal;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * Admission of a route for a run that starts now, such as a conversation turn: AI Models locks the assignment and its
 * model, resolves them and freezes their price. A route whose model is gone answers {@code LlmModelUnavailableException},
 * as AI Models' own admission does. After admission, a run asks whether the target's connection is paused.
 */
public interface RunModelStarts {
    /** Admits the route for a run that starts now and freezes its price. */
    AdmittedRunModel admit(ModelRoute route);

    /**
     * Whether the target's provider connection refuses calls now, after failures. A connection that waits for its probe
     * does not.
     */
    boolean isPaused(ModelTarget target);

    /** Whether {@code price} is a price that {@link #admit} froze and AI Models can bill from. Never throws. */
    boolean isPrice(@Nullable JsonNode price);

    /**
     * What {@code inputTokens} input and {@code outputTokens} output tokens cost at {@code price}: input at its dearest
     * rate, cache rates included, and a missing rate as zero. Exact, not rounded to the ledger. Zero for a model without
     * charge. Empty for an unpriced model or a price that AI Models cannot read.
     */
    Optional<BigDecimal> cost(JsonNode price, long inputTokens, long outputTokens);
}
