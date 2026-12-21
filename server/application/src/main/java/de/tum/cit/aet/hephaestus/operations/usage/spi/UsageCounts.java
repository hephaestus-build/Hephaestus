package de.tum.cit.aet.hephaestus.operations.usage.spi;

import java.time.LocalDateTime;
import java.util.List;

/**
 * The figures of the public usage page that one module counts. Each figure has one owner, which reads only its own
 * records and returns each figure of each half-year as an aggregate: how many workspaces add to it, its total, and the
 * largest part of one workspace. No workspace, person or record leaves the owner.
 */
public interface UsageCounts {

    /**
     * The raw counts of each half-year from {@code from} through the half-year that starts at {@code through}, from
     * event time in UTC. Trials count nowhere.
     */
    List<UsageCount> count(LocalDateTime from, LocalDateTime through);
}
