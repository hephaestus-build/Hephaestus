package de.tum.cit.aet.hephaestus.agentruns.run.model;

import de.tum.cit.aet.hephaestus.agentruns.catalog.ReasoningEffort;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * A route admitted for a run that starts now: where its calls go, the model shape the run configures, and the price
 * frozen under the admission lock. The price is opaque to the run. {@link RunModelStarts#isPrice} checks it.
 *
 * @param funding the purse that the frozen price charges, the scope that admission priced the target by
 */
public record AdmittedRunModel(
        String protocol,
        String baseUrl,
        String upstreamModelId,
        @Nullable Integer contextWindow,
        @Nullable Integer maxOutputTokens,
        @Nullable ReasoningEffort reasoningEffort,
        ModelTarget target,
        UsageFundingSource funding,
        JsonNode price,
        int timeoutSeconds) {}
