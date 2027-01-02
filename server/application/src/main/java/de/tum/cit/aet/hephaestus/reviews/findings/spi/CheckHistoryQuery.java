package de.tum.cit.aet.hephaestus.reviews.findings.spi;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.RawCheckAccess;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@RawCheckAccess
public interface CheckHistoryQuery {
    int MAX_LIMIT = 1000;

    List<CheckHistoryEntry> forDeveloper(long workspaceId, long developerAccountId, Instant since, int limit);

    boolean recordedBetween(long workspaceId, long developerAccountId, Instant after, Instant through);

    List<CheckHistoryEntry> forItem(long workspaceId, long itemId, long practiceId, int limit);

    Optional<CheckHistoryEntry> find(long workspaceId, UUID checkId, long viewerAccountId, SourceUsePurpose purpose);

    /** {@link #find} of many checks in one read, keyed by check id; a check the viewer may not read is absent. */
    Map<UUID, CheckHistoryEntry> findAll(
            long workspaceId, Collection<UUID> checkIds, long viewerAccountId, SourceUsePurpose purpose);

    /** The check one problem belongs to, as {@link #find} reads it for the viewer; empty when the viewer may not. */
    Optional<CheckHistoryEntry> findOfProblem(
            long workspaceId, UUID problemId, long viewerAccountId, SourceUsePurpose purpose);
}
