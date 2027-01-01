package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What erasures restrict and what an unfinished erasure request froze. Work that repairs the data that a provider sync
 * stored again reads it, to leave the frozen rows to their request (#6185). The Mentor reads what its own steps will
 * still redact (#5668).
 */
public interface ErasureRequestRows {
    /** Every exact identity that an erasure restricts with no team, once per provider row and subject. */
    List<PersonIdentity> erasedWithoutTeam();

    /** Every exact identity at a provider of this type that an erasure restricts, with its team if it has one. */
    List<PersonIdentity> erased(IdentityProviderType type);

    /**
     * The rows of an identity that belong to an unfinished request.
     *
     * @param everyRow whether the request has not selected the person's data again yet (#6793), also when it stopped
     *     before. It then owns each row that a late write stores, because that selection must find and count it
     * @param frozen the frozen row keys, by store
     */
    record Held(boolean everyRow, Map<String, Set<PersonDataSelection.RowKey>> frozen) {}

    /**
     * What the ERASING or FAILED request that owns the restriction of this exact identity holds: its frozen row keys,
     * for each store whose step has not recorded its receipt in that request yet: a completed step of these stores does
     * not run again, so a row restored after it is no longer the request's to erase. Nothing when no unfinished request
     * owns it. Each equivalent provider row carries the restriction and its request,
     * so the exact identity also finds a request that named an alias. Call it inside the transaction that acts on the
     * rows: it holds those requests' rows until that transaction ends, so neither a Resume nor a pass can select another
     * row meanwhile.
     */
    Held held(PersonIdentity identity);

    /**
     * What an ERASING or FAILED request froze.
     *
     * @param completed the stores whose step has a receipt
     */
    record Unfinished(PersonScope scope, Map<String, PersonDataSelection> selections, Set<String> completed) {}

    /** Every request that an erasure still has to finish. It locks nothing and joins the caller's transaction. */
    List<Unfinished> unfinished();
}
