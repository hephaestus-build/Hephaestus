package de.tum.cit.aet.hephaestus.accounts.access;

import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** A workspace member can have several verified identities even when a request selects no single actor. */
public final class CurrentScmIdentityHolder {

    private record Identity(@Nullable Long userId, Set<Long> accountActorIds) {}

    private static final ThreadLocal<Identity> IDENTITY = new ThreadLocal<>();

    private CurrentScmIdentityHolder() {}

    public static void set(@Nullable Long userId, Set<Long> accountActorIds) {
        if (userId != null && !accountActorIds.contains(userId)) {
            throw new IllegalArgumentException("The selected actor must be one of the account's actors");
        }
        IDENTITY.set(new Identity(userId, Set.copyOf(accountActorIds)));
    }

    public static Optional<Long> getUserId() {
        var identity = IDENTITY.get();
        return identity == null ? Optional.empty() : Optional.ofNullable(identity.userId());
    }

    /** All verified actors of the member, including when a source still needs to be selected. */
    public static Set<Long> getAccountActorIds() {
        return Optional.ofNullable(IDENTITY.get())
                .map(Identity::accountActorIds)
                .orElse(Set.of());
    }

    /** MUST be called in a {@code finally} so the ThreadLocal never leaks across pooled threads. */
    public static void clear() {
        IDENTITY.remove();
    }
}
