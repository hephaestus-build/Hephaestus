package de.tum.cit.aet.hephaestus.connections.provider.outline;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import java.io.Serial;
import java.time.Instant;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** The workspace's only usable Outline binding. Every supplied identifier must match it. */
public interface OutlineAccess {
    /** The binding that is active now. A step that waits after this keeps the grant that it got. */
    Optional<Grant> findActive(long workspaceId);

    /** The binding of the connection that the reference names, while it is the usable one. */
    Optional<Grant> find(WorkspaceConnectionRef ref);

    /** The grant itself while it is current. A mismatch must never select a replacement. */
    Optional<Grant> current(Grant grant);

    /**
     * The usable connection that registered {@code subscriptionId} and receives its deliveries on {@code route}. Empty
     * if the subscription is not known, the delivery came in on another route, or the connection may no longer be used.
     * The delivery then has no effect.
     */
    Optional<Grant> forDelivery(String subscriptionId, @Nullable String route);

    /** Whether a call for this grant can be made: it is current, and its stored key is readable. */
    boolean isUsable(Grant grant);

    /** Outline accepted or refused the key of this grant in a call that began at {@code askedAt}. */
    void observeKey(Grant grant, Instant askedAt, boolean refused);

    default Grant require(long workspaceId) {
        return findActive(workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Outline connection", Long.toString(workspaceId)));
    }

    /**
     * A queued operation carries the binding, never the credential or a supplier that can decrypt it. The server URL is
     * part of it, because a configuration change can move the URL and keep the connection's generations.
     */
    record Grant(long workspaceId, String teamId, String serverUrl, ConnectionFencingToken connection) {
        // Paging and resilience retries are synchronous. Bind only the check and the observer for this call,
        // never the credential or a transaction spanning the network.
        private static final ScopedValue<Runnable> ATTEMPT_CHECK = ScopedValue.newInstance();
        private static final ScopedValue<BiConsumer<Instant, Boolean>> KEY_OBSERVER = ScopedValue.newInstance();

        public <T extends @Nullable Object> T call(OutlineAccess access, Supplier<T> request) {
            Runnable check = () -> requireCurrent(access);
            check.run();
            return ScopedValue.where(ATTEMPT_CHECK, check)
                    .where(KEY_OBSERVER, (askedAt, refused) -> access.observeKey(this, askedAt, refused))
                    .call(request::get);
        }

        public static void checkAttempt() {
            if (ATTEMPT_CHECK.isBound()) ATTEMPT_CHECK.get().run();
        }

        /** Without a grant the key is not the one that a connection uses, such as a new key before it is stored. */
        public static void observeKey(Instant askedAt, boolean refused) {
            if (KEY_OBSERVER.isBound()) KEY_OBSERVER.get().accept(askedAt, refused);
        }

        public void requireCurrent(OutlineAccess access) {
            if (access.current(this).isEmpty()) throw new ChangedException();
        }

        public WorkspaceConnectionRef ref() {
            return new WorkspaceConnectionRef(connection.kind(), workspaceId, teamId, connection.connectionId());
        }

        /** Whether the connection has not started again and has the same key since these generations were read. */
        public boolean isOf(long lifecycleGeneration, long credentialGeneration) {
            return connection.lifecycleGeneration() == lifecycleGeneration
                    && connection.credentialGeneration() == credentialGeneration;
        }

        public long connectionId() {
            return connection.connectionId();
        }
    }

    /** The admitted connection or its key changed. A call that ends with this did not send its next request. */
    final class ChangedException extends ResponseStatusException {
        @Serial
        private static final long serialVersionUID = 1L;

        public ChangedException() {
            super(HttpStatus.CONFLICT, "The Outline connection changed. Reload the page and try again.");
        }
    }
}
