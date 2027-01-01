package de.tum.cit.aet.hephaestus.accounts.identities.access;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry.ActorProfile;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** A workspace member can have several verified identities even when a request selects no single actor. */
public final class CurrentScmIdentityHolder {

    private record Identity(@Nullable Long userId, Map<Long, ActorProfile> actors) {}

    private static final ThreadLocal<Identity> IDENTITY = new ThreadLocal<>();

    private CurrentScmIdentityHolder() {}

    public static void set(@Nullable Long userId, List<ActorProfile> members) {
        var actors = members.stream().collect(Collectors.toUnmodifiableMap(ActorProfile::actorId, Function.identity()));
        if (userId != null && !actors.containsKey(userId)) {
            throw new IllegalArgumentException("The selected actor must be one of the account's actors");
        }
        IDENTITY.set(new Identity(userId, actors));
    }

    public static Optional<Long> getUserId() {
        var identity = IDENTITY.get();
        return identity == null ? Optional.empty() : Optional.ofNullable(identity.userId());
    }

    /** All verified actors of the member, including when a source still needs to be selected. */
    public static Set<Long> getAccountActorIds() {
        return getAccountActors().keySet();
    }

    public static Map<Long, ActorProfile> getAccountActors() {
        var identity = IDENTITY.get();
        return identity == null ? Map.of() : identity.actors();
    }

    /** MUST be called in a {@code finally} so the ThreadLocal never leaks across pooled threads. */
    public static void clear() {
        IDENTITY.remove();
    }
}
