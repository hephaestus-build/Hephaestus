package de.tum.cit.aet.hephaestus.reviews.model;

import org.springframework.modulith.NamedInterface;

/** SQL filters use the two versions that {@code ck_result_evidence_version} permits, and what a cleared result holds. */
@NamedInterface(name = "model", propagate = false)
public final class EvidenceVersion {
    private EvidenceVersion() {}

    /**
     * Migrated history (ADR 0070 F-1) stays read-only. It is never current or newly delivered.
     * Raising its version would claim a capture contract that it never had.
     * A trigger refuses this value on new results.
     */
    public static final short MIGRATED = 0;

    /**
     * The summary of a migrated result after its text was cleared, unless it never had one. It then holds no
     * explanation, example or coverage. {@code guard_result_facts} refuses every other change of the text of a result.
     */
    public static final String CLEARED_SUMMARY = "Erased text";

    /**
     * The evidence of a cleared result without recorded source kinds, as SQL. Its citation names no source, so the
     * source check still withholds the result. A cleared result with recorded source kinds holds no evidence.
     */
    public static final String CLEARED_EVIDENCE = "CAST('{\"citations\":[{}]}' AS jsonb)";

    /** Evidence captured under the established capture contract. */
    public static final short CAPTURED = 1;
}
