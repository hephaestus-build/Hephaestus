package de.tum.cit.aet.hephaestus.work.spi;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Set;

/** Current provider access to work shown in a person's feedback. */
public interface RecipientWork {
    record Facts(Set<Long> readable, Map<Long, Instant> finishedAt) {}

    Facts read(long workspaceId, long accountId, Collection<Long> itemIds);
}
