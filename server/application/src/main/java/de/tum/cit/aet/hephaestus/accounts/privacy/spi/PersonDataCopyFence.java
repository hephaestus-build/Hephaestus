package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import org.springframework.jdbc.core.JdbcOperations;

/** Capture admission and the frozen erasure scope must be serialized across all runtime roles. */
public interface PersonDataCopyFence {
    Lease capture();

    Lease erase();

    /** Short READ_COMMITTED writes retain capture admission until their transaction commits. */
    void holdForCapture();

    /** Short progress writes skip their frame when an erasure owns capture admission. */
    boolean tryHoldForCapture();

    /** Whether the caller's transaction already holds the fence for a capture, so an erasure waits for its commit. */
    boolean heldForCapture();

    void holdForErasure();

    /**
     * Queues admission behind existing captures for a bounded time, and longer if an erasure runs. The transaction must
     * roll back on timeout.
     */
    void holdForErasureInRequest();

    interface Lease extends AutoCloseable {
        /** Uses the leased session outside a source reader's transaction; never closes the session. */
        JdbcOperations jdbc();

        @Override
        void close();

        /**
         * The creating thread stops using this lease, which stays open until it is closed, possibly on another thread.
         * A request of that thread in the other mode then waits for it, as a request of any other thread would.
         */
        default void detach() {}
    }
}
