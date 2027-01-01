package de.tum.cit.aet.hephaestus.context.queries;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** A provider link is visible only while its occurrence and both endpoints are readable together. */
public interface WorkRelations {
    record Root(
            ItemRef item,
            ProviderReference.Visible reference,
            @Nullable String revision) {}

    /** Non-repository activity needs only one admitted link per root. */
    default Map<Long, List<WorkRelationDTO>> related(long workspaceId, long accountId, List<Root> roots) {
        return Map.of();
    }

    List<WorkRelationDTO> related(
            ItemRef root, long accountId, ProviderReference.Visible reference, @Nullable String revision, int limit);
}
