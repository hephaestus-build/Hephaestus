package de.tum.cit.aet.hephaestus.work.api;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** A provider link is visible only while its occurrence and both endpoints are readable together. */
public interface WorkRelations {
    List<WorkRelationDTO> related(
            ItemRef root, long accountId, ProviderReference.Visible reference, @Nullable String revision, int limit);
}
