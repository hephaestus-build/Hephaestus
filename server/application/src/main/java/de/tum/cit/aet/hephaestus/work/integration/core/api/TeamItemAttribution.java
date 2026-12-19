package de.tum.cit.aet.hephaestus.work.integration.core.api;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamItems;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Applies person-data restrictions to submitted work, using the kind stored by the submission module. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class TeamItemAttribution {
    private final TeamItems items;
    private final PersonProcessingSuppression suppression;

    /** Reads each kind once. A missing item or a kind with no attribution owner cannot be read. */
    public Read check(long workspaceId, Collection<Long> itemIds) {
        if (itemIds.isEmpty()) return new Read(workspaceId, Set.of());
        var kinds = items.kindsOf(workspaceId, itemIds);
        var byKind = new HashMap<String, Set<Long>>();
        kinds.forEach((id, kind) ->
                byKind.computeIfAbsent(kind, key -> new HashSet<>()).add(id));
        var readable = new HashSet<>(kinds.keySet());
        byKind.forEach((kind, ids) -> readable.removeAll(suppression.suppressedSources(workspaceId, kind, ids)));
        return new Read(workspaceId, Set.copyOf(readable));
    }

    /** The attribution decision for one read. Reuse it for that read only. */
    public static final class Read {
        private final long workspaceId;
        private final Set<Long> readable;

        private Read(long workspaceId, Set<Long> readable) {
            this.workspaceId = workspaceId;
            this.readable = readable;
        }

        public boolean allows(long workspaceId, long teamItemId) {
            return this.workspaceId == workspaceId && readable.contains(teamItemId);
        }
    }
}
