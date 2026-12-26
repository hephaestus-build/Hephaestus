package de.tum.cit.aet.hephaestus.connections.provider.outline.client;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentGrant;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import java.time.Instant;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/** The stored keys. No other module gets one: it names the grant, and the client reads the key for the call. */
public interface OutlineKeys {
    /**
     * The key of this grant, decrypted from the row that supplied its address. Empty when none is stored.
     *
     * @throws ConnectionEndedException when the grant is no longer current
     */
    Optional<BearerToken> keyOf(DocumentGrant grant);

    void requireCurrent(DocumentGrant grant);

    void observeKey(DocumentGrant grant, Instant askedAt, boolean refused);

    final class Attempt {
        private Attempt() {}

        // Paging and resilience retries are synchronous. Bind only the check and the observer for this call,
        // never the credential or a transaction spanning the network.
        private static final ScopedValue<Runnable> ATTEMPT_CHECK = ScopedValue.newInstance();
        private static final ScopedValue<BiConsumer<Instant, Boolean>> KEY_OBSERVER = ScopedValue.newInstance();

        public static <T extends @Nullable Object> T call(
                OutlineKeys access, DocumentGrant grant, Supplier<T> request) {
            Runnable check = () -> access.requireCurrent(grant);
            check.run();
            return ScopedValue.where(ATTEMPT_CHECK, check)
                    .where(KEY_OBSERVER, (askedAt, refused) -> access.observeKey(grant, askedAt, refused))
                    .call(request::get);
        }

        public static void checkAttempt() {
            if (ATTEMPT_CHECK.isBound()) ATTEMPT_CHECK.get().run();
        }

        /** Without a grant the key is not the one that a connection uses, such as a new key before it is stored. */
        public static void observeKey(Instant askedAt, boolean refused) {
            if (KEY_OBSERVER.isBound()) KEY_OBSERVER.get().accept(askedAt, refused);
        }
    }
}
