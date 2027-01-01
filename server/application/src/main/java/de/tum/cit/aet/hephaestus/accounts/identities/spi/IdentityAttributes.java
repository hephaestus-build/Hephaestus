package de.tum.cit.aet.hephaestus.accounts.identities.spi;

import java.util.List;
import java.util.Optional;

public interface IdentityAttributes {

    /** The stored identifier of the account's active identity for this registration. */
    Optional<String> identifierOf(long accountId, String providerRegistrationId);

    /**
     * At most {@code limit} account IDs with an active identity that holds the normalized value for this registration.
     * The account behind it can have any status: a blocked holder still makes the value ambiguous. A caller that acts
     * on a holder checks that the account is active.
     */
    List<Long> holdersOf(String providerRegistrationId, String normalizedValue, int limit);

    /** The account's stored identifiers and their login registrations for person export and erasure. */
    List<StoredIdentifier> storedIdentifiers(long accountId);

    record StoredIdentifier(String providerRegistrationId, String identifier) {}
}
