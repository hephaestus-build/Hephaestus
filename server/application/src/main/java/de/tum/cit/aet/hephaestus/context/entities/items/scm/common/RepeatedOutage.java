package de.tum.cit.aet.hephaestus.context.entities.items.scm.common;

import de.tum.cit.aet.hephaestus.platform.web.errors.TransientFailures;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * Ends a pass over many items when the provider is down. The client asks each read of an outage several times with waits
 * between them, so a pass that goes on would wait for each item that is left. One item whose read always fails must not
 * keep the pass from the items behind it, so the pass ends at the second outage in a row.
 */
public final class RepeatedOutage {
    private int inARow;

    /**
     * The items in the order in which a pass reads them. In a fixed order, two neighbours that always fail end each pass
     * at the same place, and no pass reads the items behind them.
     */
    public static <T> List<T> inRandomOrder(Collection<T> items) {
        List<T> order = new ArrayList<>(items);
        Collections.shuffle(order);
        return order;
    }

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
