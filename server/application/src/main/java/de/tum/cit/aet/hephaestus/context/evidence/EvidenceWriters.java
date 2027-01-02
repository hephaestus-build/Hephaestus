package de.tum.cit.aet.hephaestus.context.evidence;

import java.util.Set;
import tools.jackson.databind.JsonNode;

/** The people whose words a run gets beside its pin. */
public interface EvidenceWriters {
    /**
     * @param keys the {@link SourceDependencies#writer key} of each person
     * @param accounts the account of each person who had one when the words were recorded
     */
    record Writers(Set<String> keys, Set<Long> accounts) {
        public Writers {
            keys = Set.copyOf(keys);
            accounts = Set.copyOf(accounts);
        }
    }

    /**
     * Records {@code writers} with the pin, so that an erasure of one of them ends what the run got and said. Call it
     * after {@link PinnedEvidence#permits}, in the transaction that decides what the run gets. The writers are no
     * condition of the pin: the work itself can have lost their words since.
     */
    void addWriters(long workspaceId, JsonNode pin, Writers writers);
}
