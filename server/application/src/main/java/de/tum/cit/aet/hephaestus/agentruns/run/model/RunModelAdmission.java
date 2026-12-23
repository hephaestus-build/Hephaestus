package de.tum.cit.aet.hephaestus.agentruns.run.model;

import java.util.Optional;
import tools.jackson.databind.JsonNode;

/**
 * Admission of a route for a run that starts later, such as a queued review: AI Models locks the assignment and its
 * model, resolves them and freezes their price. A route whose model is gone answers
 * {@code LlmModelUnavailableException}, as AI Models' own admission does.
 */
public interface RunModelAdmission {
    /** Admits the route and freezes its model with its price, for a run that starts later. */
    FrozenRunModel freeze(ModelRoute route);

    /**
     * Admits the route again for a run that froze {@code frozen} earlier. Empty when the route's tier slot changed, its
     * model is not available, or it no longer resolves to the frozen model. An earlier frozen price stays. A refusal
     * here leaves the caller's transaction usable.
     */
    Optional<FrozenRunModel> readmit(ModelRoute route, JsonNode frozen);

    /**
     * Whether the route's tier slot and its available model are still the ones of {@code frozen}, by the comparison of
     * {@link #readmit}. It locks and prices nothing. A frozen model that cannot be read answers no.
     */
    boolean stillResolvesTo(ModelRoute route, JsonNode frozen);

    /** The facts of a model frozen earlier. A frozen model of another schema version is refused. */
    FrozenRunModel read(JsonNode frozen);

    /** The schema version that {@link #read} accepts, for a query that selects frozen models. */
    int schemaVersion();

    /** A copy of {@code frozen} that holds the number of sessions a review runs at once in its call pool. */
    JsonNode withSessionLimit(JsonNode frozen, int sessionLimit);

    /** The session limit that {@link #withSessionLimit} stored, or 0 when there is none. */
    int sessionLimit(JsonNode frozen);

    /** The model the route resolves to now. */
    ModelPin pin(ModelRoute route);

    /** {@link #pin}, or empty when the route's model is not available. */
    Optional<ModelPin> pinIfAvailable(ModelRoute route);
}
