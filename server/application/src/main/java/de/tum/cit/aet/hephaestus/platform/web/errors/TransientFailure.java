package de.tum.cit.aet.hephaestus.platform.web.errors;

/**
 * An exception that says the same work can succeed later, such as a provider's rate limit.
 * {@link TransientFailures} cannot name such a type, because {@code platform}
 * does not know its callers. An exception that can also mean a permanent failure does not implement this interface:
 * work that meets a transient failure is tried again later, within the limit of its caller.
 */
public interface TransientFailure {}
