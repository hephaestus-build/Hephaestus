package de.tum.cit.aet.hephaestus.practices.spi;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * What a review's latest job ran on, for a trial's scorable read (ADR 0165, amendment of 2026-12-06). It holds no work
 * text.
 *
 * @param requestedModel the model that the job's frozen route asked the provider for
 * @param recordedModels the distinct models of the review's usage ledger rows; a row can open before a provider answers
 * @param latencyMillis how long the job ran, from its start to its end; null while it has not ended
 * @param limitations what the capture could not include, by source
 */
public record ReviewRunFacts(
        @Nullable String requestedModel,
        List<String> recordedModels,
        @Nullable Long latencyMillis,
        List<SourceLimitations> limitations) {
    public ReviewRunFacts {
        recordedModels = List.copyOf(recordedModels);
        limitations = List.copyOf(limitations);
    }

    /** The limitation codes that the capture recorded for one source. */
    public record SourceLimitations(String source, List<String> codes) {
        public SourceLimitations {
            codes = List.copyOf(codes);
        }
    }
}
