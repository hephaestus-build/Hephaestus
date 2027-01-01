package de.tum.cit.aet.hephaestus.context.evidence;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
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

    record Evidence(Check check, List<UUID> receipts, Set<SourceKind> current) {
        public long workspaceId() {
            return check.access().workspaceId();
        }
    }

    /** Only versions known from the saved record. */
    Evidence evidence(Check check);

    /** Confirm just the requested sources outside the page transaction. Recheck the selection before use. */
    Set<SourceKind> confirm(Evidence evidence, Set<SourceKind> sources);

    Map<UUID, Instant> times(long workspaceId, Collection<UUID> checks);
}
