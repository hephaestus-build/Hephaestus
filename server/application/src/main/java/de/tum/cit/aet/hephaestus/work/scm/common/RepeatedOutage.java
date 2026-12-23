package de.tum.cit.aet.hephaestus.work.scm.common;

import de.tum.cit.aet.hephaestus.platform.errors.TransientFailures;

/**
 * Ends a pass over many items when the provider is down. The client asks each read of an outage several times with waits
 * between them, so a pass that goes on would wait for each item that is left. One item whose read always fails must not
 * keep the pass from the items behind it, so the pass ends at the second outage in a row.
 */
public final class RepeatedOutage {
    private int inARow;

    /** An item is read. An item that needs no read says nothing about the provider. */
    public void answered() {
        inARow = 0;
    }

    public void failed(Throwable failure) {
        inARow = TransientFailures.isTransient(failure) ? inARow + 1 : 0;
    }

    public boolean endsThePass() {
        return inARow > 1;
    }
}
