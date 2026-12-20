package de.tum.cit.aet.hephaestus.reviews.model;

import org.springframework.modulith.NamedInterface;

/** SQL filters use the two values that {@code ck_result_evidence_version} permits. */
@NamedInterface(name = "model", propagate = false)
public final class EvidenceVersion {
    private EvidenceVersion() {}

    /**
     * Migrated history (ADR 0070 F-1) stays read-only. It is never current or newly delivered.
     * Raising its version would claim a capture contract that it never had.
     * A trigger refuses this value on new results.
     */
    public static final short MIGRATED = 0;

    /** Evidence captured under the established capture contract. */
    public static final short CAPTURED = 1;
}
