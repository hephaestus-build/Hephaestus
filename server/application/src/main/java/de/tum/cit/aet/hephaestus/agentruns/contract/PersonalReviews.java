package de.tum.cit.aet.hephaestus.agentruns.contract;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Reviews that the person requested, that name them, that have results about them or that copied their work. */
public interface PersonalReviews {
    Set<UUID> reviewIds(
            @Nullable Long accountId,
            List<Long> scmArtifactIds,
            List<Long> conversationIds,
            List<Long> outlineDocumentIds);
}
