package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/** An admin's own comparisons of practice versions on saved work. One that is not the caller's own is not found. */
@NamedInterface(name = "review", propagate = false)
public interface TrialComparisons {
    /** Estimates the cost at the current prices. It opens no call and holds no budget. */
    ComparisonPlanDTO plan(PersonAct act, long ws, ComparisonRequestDTO request);

    /** Queues a test of each version. The same key and request return the comparison that they already started. */
    ComparisonStartedDTO start(PersonAct act, long ws, UUID key, ComparisonRequestDTO request);

    /** Cancels one test. The other test goes on. */
    void cancelTrial(PersonAct act, long ws, UUID trial);

    /** Reads the comparison with the note of its case. */
    Report report(PersonAct act, long ws, UUID comparison);

    /**
     * @param costsUsd the measured cost by review, with estimates and unknown costs omitted
     * @param models the model that each test called, by review. A test without a call has no entry.
     */
    @NamedInterface(name = "review", propagate = false)
    record Report(
            SavedCaseDTO saved,
            Instant startedAt,
            List<UUID> reviewIds,
            Map<UUID, BigDecimal> costsUsd,
            Map<UUID, String> models) {}
}
