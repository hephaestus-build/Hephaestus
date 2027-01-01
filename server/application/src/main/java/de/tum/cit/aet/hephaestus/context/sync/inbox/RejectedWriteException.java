package de.tum.cit.aet.hephaestus.context.sync.inbox;

/**
 * Carries a write that the inbox refused through the handler. It is no {@code DataAccessException}, so a handler that
 * contains a failed write of its own cannot also contain a lost or busy lease. {@link ProviderEventDispatch} rethrows the cause.
 */
final class RejectedWriteException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    RejectedWriteException(RuntimeException cause) {
        super(cause);
    }
}
