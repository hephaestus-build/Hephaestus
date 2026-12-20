package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.List;
import java.util.function.Consumer;

/**
 * A {@link PersonDataContributor} whose erasure step first removes copies outside Hephaestus. The erasure waits at the
 * step while a removal is pending, and lists for the administrator each one that ended without removing its copy.
 */
public interface ExternalRemovals {
    /**
     * Runs the store's erasure preparation in place of {@link PersonDataContributor#prepareErasure}. The preparation
     * hands {@code record} its removals inside the transaction that writes them, before it commits. {@code record}
     * writes the erasure's record of them, so a crash loses both or neither, and a disconnect after the commit finds
     * each removal on the request.
     */
    void prepareRemovals(
            PersonDataSelection selection, PersonScope frozenScope, Consumer<List<ExternalRemoval>> record);

    /**
     * The store's removals and how each stands. Read on every pass of the step and by the administrator's listing; it
     * locks nothing and reads nothing for a person without an account.
     */
    List<ExternalRemoval> externalRemovals(PersonDataSelection selection, PersonScope frozenScope);
}
