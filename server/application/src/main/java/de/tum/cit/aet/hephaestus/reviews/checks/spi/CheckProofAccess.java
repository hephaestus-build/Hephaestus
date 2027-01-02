package de.tum.cit.aet.hephaestus.reviews.checks.spi;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.review.spi.RawCheckAccess;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

@RawCheckAccess
public interface CheckProofAccess {
    /** The ids of the loaded {@code rows} whose current proof {@code purpose} may use, checked together. */
    Set<UUID> permitsAll(long workspaceId, Collection<CheckFacts> rows, SourceUsePurpose purpose);

    /**
     * Runs {@code read} as one read of the workspace: every check inside it shares its lookups, so a work item, source,
     * person, account or capture job that several checks reach is looked up once. Changes no answer.
     */
    <T> T asOneRead(long workspaceId, Supplier<T> read);
}
