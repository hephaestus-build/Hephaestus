package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewUsageSnapshot;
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

    /** The caller's active comparisons, only while the saved work remains readable. */
    List<ActiveComparisonDTO> active(PersonAct act, long ws);

    /** Cancels one test. The other test goes on. */
    void cancelTrial(PersonAct act, long ws, UUID trial);

    /** Reads the comparison with the note of its case. */
    Report report(PersonAct act, long ws, UUID comparison);

    /** @param models the model that each test called, by review; a test without a call has no entry */
    @NamedInterface(name = "review", propagate = false)
    record Report(
            SavedCaseDTO saved,
            Instant startedAt,
            List<UUID> reviewIds,
            Map<UUID, ReviewUsageSnapshot> usage,
            Map<UUID, String> models) {}
}
