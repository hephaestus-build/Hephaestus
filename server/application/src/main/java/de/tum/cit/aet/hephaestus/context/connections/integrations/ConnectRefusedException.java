package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy.ConnectFinalization;

/**
 * An adapter refuses a verified callback in the transaction that stores its connection, after it holds the locks. The
 * transaction rolls back, and the person gets the reason as from {@link RedirectConnectionStrategy#finalizeConnect}.
 */
public final class ConnectRefusedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final transient ConnectFinalization.Failed refusal;

    public ConnectRefusedException(ConnectFailure failure, String reason) {
        super(reason);
        this.refusal = new ConnectFinalization.Failed(failure, reason);
    }

    public ConnectFinalization.Failed refusal() {
        return refusal;
    }
}
