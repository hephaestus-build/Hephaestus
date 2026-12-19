package de.tum.cit.aet.hephaestus.workspaces.integration.core.spi;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What a project team decided about the problems of its submitted work, as other modules read it (ADR 0165). The
 * project module implements it.
 */
public interface TeamDecisions {

    /**
     * The current record of each of the team's decision chains on {@code teamItemId}: the record that no other record
     * supersedes, one per chain. The newest decision comes first, then the lower id. Another team's or another
     * workspace's record is never in it.
     */
    List<Head> current(long workspaceId, UUID teamId, long teamItemId);

    /** The current record of one chain, without its author. The note is the team's own words, as stored. */
    record Head(
            UUID id,
            UUID rootId,
            long practiceId,
            String problemIdentity,
            UUID versionId,
            DecisionState state,
            @Nullable String note,
            Instant decidedAt) {}
}
