package de.tum.cit.aet.hephaestus.reviews.spi;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;

/** @param itemRemoved whether the scanned work is gone: such a scan can reach nobody, so it only ends */
public record ScanExecutionSnapshot(
        ReviewSnapshot review,
        ReviewStatus status,
        BigDecimal budgetUsd,
        Instant createdAt,
        boolean cancellationRequested,
        boolean itemRemoved,
        boolean inventoryRecorded,
        boolean inventoryComplete,
        Set<Long> listedPracticeIds,
        long listed,
        long judged,
        long reused,
        long withheld) {
    public ScanExecutionSnapshot {
        listedPracticeIds = Set.copyOf(listedPracticeIds);
    }
}
