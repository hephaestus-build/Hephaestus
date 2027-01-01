package de.tum.cit.aet.hephaestus.context.evidence;

import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** The kept work of a saved case. The caller checks who owns the case before calling these. */
public interface CaseEvidence {
    boolean permitsCase(PinnedSources.Access access, UUID id, JsonNode pin);

    JsonNode readCase(PinnedSources.Access access, UUID id, JsonNode pin, JsonNode query);

    JsonNode saveCase(PinnedSources.Access access, UUID id, long itemId, String revision);

    /** Promote a saved Case's provisional references in the transaction that creates its row. */
    void commitCase(long workspaceId, UUID id);

    /** Removal needs the saved copies and their references, even when the source is no longer available. */
    interface Removal {
        /** A case without a copy stays as it is, so a repeated call is safe. */
        void removeCase(long workspaceId, UUID id, long itemId);
    }
}
