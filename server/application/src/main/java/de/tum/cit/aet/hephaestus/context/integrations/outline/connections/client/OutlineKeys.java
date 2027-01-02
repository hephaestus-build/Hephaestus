package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Access;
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
    Optional<BearerToken> keyOf(Access grant);

    /** @throws ConnectionEndedException when the grant is no longer current, or may not be used for this purpose now */
    void requireCurrent(Access grant, ConnectionPurpose purpose);

    void observeKey(Access grant, Instant askedAt, boolean refused);

    final class Attempt {
        private Attempt() {}

        // Paging and resilience retries are synchronous. Bind only the check and the observer for this call,
        // never the credential or a transaction spanning the network.
        private static final ScopedValue<Runnable> ATTEMPT_CHECK = ScopedValue.newInstance();
        private static final ScopedValue<BiConsumer<Instant, Boolean>> KEY_OBSERVER = ScopedValue.newInstance();

        public static <T extends @Nullable Object> T call(OutlineKeys access, Access grant, Supplier<T> request) {
            return call(access, grant, ConnectionPurpose.WORK, request);
        }

        public static <T extends @Nullable Object> T call(
                OutlineKeys access, Access grant, ConnectionPurpose purpose, Supplier<T> request) {
            Runnable check = () -> access.requireCurrent(grant, purpose);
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
