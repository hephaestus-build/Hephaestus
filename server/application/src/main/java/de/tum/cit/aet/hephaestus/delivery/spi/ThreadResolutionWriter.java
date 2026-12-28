package de.tum.cit.aet.hephaestus.delivery.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.delivery.contract.MessageOwner;
import org.jspecify.annotations.Nullable;

/** Resolves and reopens the provider thread that an owned note on the work starts. */
public interface ThreadResolutionWriter {
    IntegrationKind kind();

    /**
     * The provider account this writer acts as, by its provider id, such as the bot of a GitHub App. A thread event with
     * this actor can be Hephaestus's own. Null when the provider cannot say now.
     */
    @Nullable
    String actor(MessageOwner.ThreadPlace target);

    /**
     * Resolves or reopens the thread of one owned note, as {@code actor}, the account that {@link #actor} named. The
     * thread must still start with that note. A resolve needs the owned note to be the newest one: a person's later
     * reply refuses it. A thread that another account resolved is {@link ThreadChange.Outcome#TAKEN}: Hephaestus neither
     * reopens it nor counts it as its own. A reopen needs the provider to name {@code actor} as the resolver. A thread
     * already in the asked state otherwise is {@link ThreadChange.Outcome#DONE}, so a repeated attempt is safe.
     */
    ThreadChange resolveThread(
            MessageOwner.ThreadPlace target, MessageOwner.Address copy, boolean resolved, String actor);

    /** Reads the state of the thread of an owned note. Null when the state cannot be proved. */
    default @Nullable Boolean readResolved(MessageOwner.ThreadPlace target, MessageOwner.Address copy) {
        return null;
    }

    /**
     * Whether Hephaestus may reopen a thread that it resolved here. Only when the provider can tell the thread event of
     * Hephaestus's own reopen from a person's: otherwise its own write would hand the thread to people.
     */
    default boolean reopensThreads() {
        return true;
    }
}
