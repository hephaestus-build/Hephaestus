package de.tum.cit.aet.hephaestus.connections.outline;

import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionModeConflictException;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import java.io.Serial;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** The workspace's only usable Outline binding. Every supplied identifier must match it. */
@NamedInterface(name = "api", propagate = false)
public interface OutlineAccess {
    /** The binding that is active now. A step that waits after this keeps the grant that it got. */
    Optional<Install> findActive(long workspaceId);

    /** The binding of the connection that the reference names, while it is the usable one. */
    Optional<Install> find(IntegrationRef ref);

    /** Check the admitted grant before reading its credential. A mismatch must never select a replacement. */
    Optional<Install> current(Grant grant);

    /** Recheck under the lifecycle lock in the transaction applying a provider deletion or status change. */
    boolean hold(Grant grant);

    /** Nonblocking final check for a transaction that has already admitted authors. */
    boolean tryHold(Grant grant);

    /**
     * The usable connection that registered {@code subscriptionId} and receives its deliveries on {@code route}. Empty
     * if the subscription is not known, the delivery came in on another route, or the connection may no longer be used.
     * The delivery then has no effect.
     */
    Optional<Grant> forDelivery(String subscriptionId, @Nullable String route);

    /** Outline accepted or refused the key of this grant. */
    void observeKey(Grant grant, String key, boolean refused);

    default Install require(long workspaceId) {
        return findActive(workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Outline connection", Long.toString(workspaceId)));
    }

    /**
     * A queued operation carries the binding, never the credential or a supplier that can decrypt it. The server URL is
     * part of it, because a configuration change can move the URL and keep the connection's generations.
     */
    @NamedInterface(name = "api", propagate = false)
    record Grant(long workspaceId, String teamId, String serverUrl, ConnectionGrant connection) {
        // Paging and resilience retries are synchronous. Bind only the check and the observer for this call,
        // never the credential or a transaction spanning the network.
        private static final ScopedValue<Runnable> ATTEMPT_CHECK = ScopedValue.newInstance();
        private static final ScopedValue<BiConsumer<String, Boolean>> KEY_OBSERVER = ScopedValue.newInstance();

        public <T extends @Nullable Object> T call(OutlineAccess access, Supplier<T> request) {
            Runnable check = () -> requireCurrent(access);
            check.run();
            return ScopedValue.where(ATTEMPT_CHECK, check)
                    .where(KEY_OBSERVER, (key, refused) -> access.observeKey(this, key, refused))
                    .call(request::get);
        }

        static void checkAttempt() {
            if (ATTEMPT_CHECK.isBound()) ATTEMPT_CHECK.get().run();
        }

        /** Without a grant the key is not the one that a connection uses, such as a new key before it is stored. */
        static void observeKey(String key, boolean refused) {
            if (KEY_OBSERVER.isBound()) KEY_OBSERVER.get().accept(key, refused);
        }

        public void requireCurrent(OutlineAccess access) {
            if (access.current(this).isEmpty()) throw changed();
        }

        public void requireHeld(OutlineAccess access) {
            if (!access.hold(this)) throw changed();
        }

        private static ChangedException changed() {
            return new ChangedException();
        }

        public IntegrationRef ref() {
            return new IntegrationRef(connection.kind(), workspaceId, teamId, connection.connectionId());
        }

        public long connectionId() {
            return connection.connectionId();
        }
    }

    /** The admitted connection or its key changed. A call that ends with this did not send its next request. */
    final class ChangedException extends ConnectionModeConflictException {
        @Serial
        private static final long serialVersionUID = 1L;

        private ChangedException() {
            super("The Outline connection changed. Reload the page and try again.");
        }
    }

    /** Local mirror reads and removal need no key. Decrypt only for a provider call, from the row that supplied the URL. */
    @NamedInterface(name = "api", propagate = false)
    record Install(Grant grant, Supplier<Optional<BearerToken>> readCredential) {
        public long workspaceId() {
            return grant.workspaceId();
        }

        public long connectionId() {
            return grant.connectionId();
        }

        public String serverUrl() {
            return grant.serverUrl();
        }

        public Optional<BearerToken> bearer() {
            return readCredential.get();
        }

        public Optional<String> token() {
            return bearer().map(BearerToken::token);
        }

        public String requireToken() {
            return token().orElseThrow(
                            () -> new EntityNotFoundException("Outline connection", Long.toString(workspaceId())));
        }
    }
}
