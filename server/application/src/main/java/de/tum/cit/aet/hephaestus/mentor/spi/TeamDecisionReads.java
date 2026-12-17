package de.tum.cit.aet.hephaestus.mentor.spi;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The team decisions that the team mentor's packet reads (ADR 0165). The module that stores submitted work implements
 * it over the decisions of its team items, so the mentor reads no integration type.
 */
public interface TeamDecisionReads {

    /**
     * The current record of each of the team's decision chains on {@code teamItemId}: the record that no other record
     * supersedes, one per chain. Another team's or another workspace's record is never in it.
     */
    List<Head> current(long workspaceId, UUID teamId, long teamItemId);

    /**
     * The current record of one chain. It names no one: who decided never enters a packet (RV3-N1). The note is the
     * team's own words, as stored.
     *
     * @param versionId the version whose problem the decision is on
     */
    record Head(
            UUID id,
            UUID rootId,
            long practiceId,
            String problemIdentity,
            UUID versionId,
            State state,
            @Nullable String note,
            Instant decidedAt) {}

    /** What the team decided about the problem. */
    enum State {
        OPEN,
        ACTED_ON,
        DISMISSED
    }
}
