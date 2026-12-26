package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongFunction;

/**
 * Recognizes an email address of an erased person that Git gives back after the provider stopped naming an account for
 * it. Only a keyed hash of the address is kept, without the person: nobody can read the address from it, and only a
 * holder of the system key can compare one with it.
 */
public interface ErasedAddresses {
    /** Whether this address belonged to an erased person at this provider. Case does not matter. */
    boolean isErased(long providerId, String address);

    /**
     * The addresses that the running erasure of this person keeps, by provider id, out of the candidates. It asks for the
     * candidates only of a provider where the erasure keeps one. The address of another erasure does not count, because it
     * can have a new owner by now.
     */
    Map<Long, Set<String>> beingErased(PersonScope person, LongFunction<? extends Collection<String>> candidates);

    /** Keeps the hash for good. Requires the caller's proof that the address is the erased person's and nobody else's. */
    void keep(long providerId, String address);

    /** The rows of the provider of this row, itself included. {@link #keep} keeps a hash at each of them. */
    List<Long> rowsOfSameProvider(long providerId);
}
