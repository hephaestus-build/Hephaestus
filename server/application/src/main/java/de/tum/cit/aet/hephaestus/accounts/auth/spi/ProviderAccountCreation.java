package de.tum.cit.aet.hephaestus.accounts.auth.spi;

import java.time.Instant;

/** What a sign-in knows about when the provider created the account that signs in. */
public sealed interface ProviderAccountCreation {
    /** The date that the provider states. */
    record At(Instant date) implements ProviderAccountCreation {}

    /** The provider normally states a date, and this time it stated none that Hephaestus can read. */
    record Missing() implements ProviderAccountCreation {}

    /** Hephaestus reads no date from this provider, or this sign-in itself stores the identity. */
    record NotCompared() implements ProviderAccountCreation {}
}
