package de.tum.cit.aet.hephaestus.work.evidence;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

// A decision does not expire. The shipped records still carry expiresAt, and the bytes of a published contract never
// change (item-source-contract.mdx, Cut a contract version).
@JsonIgnoreProperties("expiresAt")
public record SourceUseDecision(
        String id,
        SourceKind sourceKind,
        SourceUsePurpose purpose,
        SourceUseBasis basis,
        SourceUseOutcome outcome,
        @Nullable String modelProcessor,
        RetentionPolicy retentionPolicy,
        ErasurePolicy erasurePolicy,
        Instant recordedAt,
        @Nullable String reviewer,
        @Nullable Instant decidedAt) {
    public SourceUseDecision {
        id = requireText(id, "id");
        Objects.requireNonNull(sourceKind, "sourceKind");
        Objects.requireNonNull(purpose, "purpose");
        Objects.requireNonNull(basis, "basis");
        Objects.requireNonNull(outcome, "outcome");
        if (modelProcessor != null && modelProcessor.isBlank()) {
            throw new IllegalArgumentException("modelProcessor must be null or non-blank");
        }
        Objects.requireNonNull(retentionPolicy, "retentionPolicy");
        Objects.requireNonNull(erasurePolicy, "erasurePolicy");
        Objects.requireNonNull(recordedAt, "recordedAt");
        if (reviewer != null && reviewer.isBlank()) {
            throw new IllegalArgumentException("reviewer must be null or non-blank");
        }
        if (reviewer == null || decidedAt == null) {
            throw new IllegalArgumentException("Source-use decision requires review metadata: " + id);
        }
    }

    /**
     * Whether this entry keeps product runtime use operational. A {@code true} result is an engineering gate,
     * never a controller or DPO approval.
     */
    public boolean permitsAt(Instant instant, SourceUsePurpose requestedPurpose) {
        Objects.requireNonNull(instant, "instant");
        Objects.requireNonNull(requestedPurpose, "requestedPurpose");
        if (purpose != requestedPurpose || instant.isBefore(recordedAt)) {
            return false;
        }
        return !instant.isBefore(Objects.requireNonNull(decidedAt));
    }

    private static String requireText(String value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value;
    }
}
