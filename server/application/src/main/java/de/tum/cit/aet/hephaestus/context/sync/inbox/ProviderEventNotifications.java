package de.tum.cit.aet.hephaestus.context.sync.inbox;

import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Wakes this server's idle claimers when a transaction that stored or queued an event commits. The server that receives
 * a delivery also claims it, so no connection listens for the commits of other servers: their claimers find an event
 * at their next poll. A {@code LISTEN} connection would sit outside the pool that the chart budgets.
 */
@Component
@ConditionalOnServerRole
public class ProviderEventNotifications {

    /** Observes committed changes and the lifetime of a handler, including a failed handler. */
    interface Observer {
        void changed();

        void process(long eventId, Runnable handler);
    }

    private final @Nullable Observer observer;
    private final List<Runnable> claimers = new CopyOnWriteArrayList<>();

    ProviderEventNotifications(@Nullable Observer observer) {
        this.observer = observer;
        if (observer != null) subscribe(observer::changed);
    }

    void process(long eventId, Runnable handler) {
        if (observer == null) handler.run();
        else observer.process(eventId, handler);
    }

    /** Finishing a lease changes the inbox but does not signal a new delivery to idle claimers. */
    void outcomeAfterCommit() {
        if (observer != null) TransactionCallbacks.afterCommit(observer::changed);
    }

    /** Calls {@code queued} after each commit that queued an event on this server. */
    public void subscribe(Runnable queued) {
        claimers.add(queued);
    }

    /** Wakes the subscribers once the caller's transaction commits. */
    void queuedAfterCommit() {
        TransactionCallbacks.afterCommit(this::queued);
    }

    /** Wakes the subscribers now, for events that are due again without a commit of this server. */
    void queued() {
        claimers.forEach(Runnable::run);
    }
}
