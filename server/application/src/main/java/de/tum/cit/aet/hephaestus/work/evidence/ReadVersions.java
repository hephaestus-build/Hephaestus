package de.tum.cit.aet.hephaestus.work.evidence;

import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Compare only the reads that a verified closure used. The pinned revision is checked separately. */
public interface ReadVersions {
    enum State {
        SAME,
        CHANGED,
        WITHDRAWN,
        UNAVAILABLE
    }

    record Check(PinnedSources.Access access, UUID id, long item, ItemVersion revision) {}

    /** Compare before taking delivery locks. The transaction verifies the same review, revision and receipt set. */
    ScopedValue.Carrier prepare(Collection<Check> checks);

    State compare(PinnedSources.Access access, UUID check, long item, ItemVersion revision);

    Set<SourceKind> currentSources(PinnedSources.Access access, UUID check, long item, ItemVersion revision);

    Map<UUID, Instant> times(long workspaceId, Collection<UUID> checks);
}
