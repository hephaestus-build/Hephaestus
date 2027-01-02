package de.tum.cit.aet.hephaestus.reviews.checks.spi;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

public interface EvidenceAuthorization {
    Set<UUID> permitsForNewDelivery(long workspaceId, Collection<ReviewCheck> practiceChecks, SourceUsePurpose purpose);

    boolean permits(long workspaceId, ReviewCheck check, SourceUsePurpose purpose);

    /**
     * The ids of the checks {@link #permits} would admit, for a whole list at once.
     *
     * <p>Membership is the whole answer: a check whose id is absent is not permitted, so a caller
     * never has to tell "denied" from "not asked about". A check that has not been persisted has no
     * id to return and is therefore never permitted — the safe direction for an authorization answer, and
     * unreachable from the read surfaces, which authorize rows they loaded from the database.
     *
     * @return the permitted check ids; never null, possibly empty
     */
    Set<UUID> permitsAll(long workspaceId, Collection<CheckFacts> practiceChecks, SourceUsePurpose purpose);

    /**
     * Runs {@code read} as one read of the workspace: every authorization inside it shares its source checks, so a
     * source cited by several of the read's queries is checked once, whatever purpose each asks for. Changes no answer.
     */
    default <T> T asOneRead(long workspaceId, Supplier<T> read) {
        return read.get();
    }
}
