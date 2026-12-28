package de.tum.cit.aet.hephaestus.reviews.spi;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record HostCoverage(
        boolean complete,
        @Nullable List<CoverageOmission> omitted,
        int reads,
        int truncatedReads,
        int failedReads,
        List<ReadReceipt> receipts,
        @Schema(hidden = true) @Nullable Boolean scopeRequired,
        @Schema(hidden = true) @Nullable DiffReviewScope scope,
        @Schema(hidden = true) @Nullable Map<String, String> workflows,
        @Schema(hidden = true) @Nullable Map<String, JsonNode> sourcesRead)
        implements ResultCoverage {
    public HostCoverage(
            boolean complete,
            @Nullable List<CoverageOmission> omitted,
            int reads,
            int truncatedReads,
            int failedReads,
            List<ReadReceipt> receipts) {
        this(complete, omitted, reads, truncatedReads, failedReads, receipts, null, null, null, null);
    }

    public HostCoverage(
            boolean complete,
            @Nullable List<CoverageOmission> omitted,
            int reads,
            int truncatedReads,
            int failedReads,
            List<ReadReceipt> receipts,
            @Nullable Boolean scopeRequired,
            @Nullable DiffReviewScope scope) {
        this(complete, omitted, reads, truncatedReads, failedReads, receipts, scopeRequired, scope, null, null);
    }

    @Override
    public HostCoverage withoutScope() {
        return scope == null && scopeRequired == null && workflows == null && sourcesRead == null
                ? this
                : new HostCoverage(complete, omitted, reads, truncatedReads, failedReads, receipts);
    }

    public HostCoverage {
        omitted = omitted == null ? null : List.copyOf(omitted);
        receipts = List.copyOf(receipts);
        workflows = workflows == null ? null : Map.copyOf(workflows);
        sourcesRead = sourcesRead == null ? null : Map.copyOf(sourcesRead);
    }
}
