package de.tum.cit.aet.hephaestus.platform.errors;

/**
 * An exception that says about itself that the same work can succeed later: a provider's rate limit, or a circuit
 * breaker that refuses calls during an outage. {@link TransientFailures} cannot name such a type, because {@code core}
 * does not know its callers. An exception that can also mean a permanent failure does not implement this interface:
 * work that meets a transient failure is tried again later, within the limit of its caller.
 */
public interface TransientFailure {}
