package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.Collection;
import java.util.Set;

/**
 * Recognizes an email address of an erased person that Git gives back after the provider stopped naming an account for
 * it. Only a keyed hash of the address is kept, without the person: nobody can read the address from it, and only a
 * holder of the system key can compare one with it.
 */
public interface ErasedAddresses {
    /** Whether this address belonged to an erased person at this provider. Case does not matter. */
    boolean isErased(long providerId, String address);

    /**
     * Those of the addresses that a person had whose erasure at this provider is not complete. After its end, an address
     * can have a new owner, and only the provider can tell.
     */
    Set<String> beingErased(long providerId, Collection<String> addresses);

    /** Keeps the hash for good. Requires the caller's proof that the address is the erased person's and nobody else's. */
    void keep(long providerId, String address);
}
