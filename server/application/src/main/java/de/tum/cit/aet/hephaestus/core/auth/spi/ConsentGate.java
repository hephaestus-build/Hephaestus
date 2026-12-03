package de.tum.cit.aet.hephaestus.core.auth.spi;

/**
 * The first-login consent rule, for a caller that must decide before the consent gate runs: the gate refuses later
 * with an answer of its own, which the caller may need to avoid.
 */
@FunctionalInterface
public interface ConsentGate {
    /** Whether the account accepted the current transparency notice, so the gate lets its requests through. */
    boolean admits(long accountId);
}
