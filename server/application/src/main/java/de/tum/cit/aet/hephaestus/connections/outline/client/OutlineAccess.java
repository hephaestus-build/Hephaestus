package de.tum.cit.aet.hephaestus.connections.outline.client;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionModeConflictException;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/** The workspace's only usable Outline binding. Every supplied identifier must match it. */
public interface OutlineAccess {
    Optional<Install> find(IntegrationRef ref);

    /** Check the admitted grant before reading its credential. A mismatch must never select a replacement. */
    Optional<Install> current(Grant grant);

    /** Recheck under the lifecycle lock in the transaction applying a provider deletion or status change. */
    boolean hold(Grant grant);

    /** Nonblocking final check for a transaction that has already admitted authors. */
    boolean tryHold(Grant grant);

    /** Outline accepted or refused the key of this grant. */
    void observeKey(Grant grant, String key, boolean refused);

    default Install require(long workspaceId) {
        return find(new IntegrationRef(IntegrationKind.OUTLINE, workspaceId, null))
                .orElseThrow(() -> new EntityNotFoundException("Outline connection", Long.toString(workspaceId)));
    }

    /** A queued operation carries the binding, never the credential or a supplier that can decrypt it. */
    record Grant(IntegrationRef ref, String serverUrl, long lifecycleGeneration, long credentialsGeneration) {
        // Paging and resilience retries are synchronous. Bind only the grant for this call,
        // never the credential or a transaction spanning the network.
        private static final ScopedValue<Call> CALL = ScopedValue.newInstance();

        private record Call(OutlineAccess access, Grant grant) {}

        public <T extends @Nullable Object> T call(OutlineAccess access, Supplier<T> request) {
            requireCurrent(access);
            return ScopedValue.where(CALL, new Call(access, this)).call(request::get);
        }

        static void checkAttempt() {
            if (CALL.isBound()) CALL.get().grant().requireCurrent(CALL.get().access());
        }

        /** Without a grant the key is not the one that a connection uses, such as a new key before it is stored. */
        static void observeKey(String key, boolean refused) {
            if (CALL.isBound()) CALL.get().access().observeKey(CALL.get().grant(), key, refused);
        }

        public void requireCurrent(OutlineAccess access) {
            if (access.current(this).isEmpty()) throw changed();
        }

        public void requireHeld(OutlineAccess access) {
            if (!access.hold(this)) throw changed();
        }

        private static ConnectionModeConflictException changed() {
            return new ConnectionModeConflictException(
                    "The Outline connection changed. Reload the page and try again.");
        }

        public long workspaceId() {
            return ref.workspaceId();
        }

        public long connectionId() {
            return Objects.requireNonNull(ref.connectionId());
        }
    }

    /** Local mirror reads and removal need no key. Decrypt only for a provider call, from the row that supplied the URL. */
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
