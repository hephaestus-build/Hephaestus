package de.tum.cit.aet.hephaestus.delivery.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.delivery.contract.MessageOwner;
import org.jspecify.annotations.Nullable;

/** Resolves the provider thread that an owned note on the work starts. */
public interface ThreadResolutionWriter {
    IntegrationKind kind();

    /**
     * The provider account this writer acts as, by its provider id, such as the bot of a GitHub App. A thread event with
     * this actor can be Hephaestus's own. Null when the provider cannot say now.
     */
    @Nullable
    String actor(MessageOwner.ThreadPlace target);

    /**
     * Resolves the thread of an owned note as the account that {@link #actor} named.
     * A later reply by a person prevents the resolve. A thread resolved by another account is
     * {@link ThreadChange.Outcome#TAKEN}. A thread already resolved by this account is
     * {@link ThreadChange.Outcome#DONE}.
     */
    ThreadChange resolveThread(MessageOwner.ThreadPlace target, MessageOwner.Address copy, String actor);

    /** Reads the state of the thread of an owned note. Null when the state cannot be proved. */
    default @Nullable Boolean readResolved(MessageOwner.ThreadPlace target, MessageOwner.Address copy) {
        return null;
    }
}
