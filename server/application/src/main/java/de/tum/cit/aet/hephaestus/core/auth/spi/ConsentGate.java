package de.tum.cit.aet.hephaestus.core.auth.spi;

/**
 * The first-login consent gate, for a caller that must decide before the gate runs. The bean exists exactly where the
 * gate runs; where it is absent, no gate refuses a request.
 */
@FunctionalInterface
public interface ConsentGate {
    /** Whether the gate lets the account's requests through: it accepted the current transparency notice. */
    boolean admits(long accountId);
}
