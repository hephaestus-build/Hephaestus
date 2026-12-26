package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.connections.connection.BootstrapPeople;
import de.tum.cit.aet.hephaestus.connections.provider.BootstrapOwner;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class BootstrapPeopleAdapter implements BootstrapPeople {
    private final UserRepository userRepository;
    private final ErasedScmPeople erased;

    @Override
    public Optional<Long> admin() {
        return userRepository.findByLogin("admin").map(User::getId);
    }

    @Override
    public Optional<LongSupplier> existing(long providerId, String login) {
        return userRepository
                .findByLoginAndProviderId(login, providerId)
                .map(user -> existingOwner(login, providerId, user.getId()));
    }

    @Override
    public long store(long providerId, BootstrapOwner owner, String login, String name) {
        long nativeId = owner.nativeId();
        Boolean bot = owner.bot();
        var userType = bot == null ? null : (bot ? User.Type.BOT : User.Type.USER);
        requireNotErased(providerId, nativeId);
        userRepository.acquireLoginLock(login, providerId);
        userRepository.freeLoginConflicts(login, nativeId, providerId);
        userRepository.upsertUser(
                nativeId,
                providerId,
                login,
                name,
                Objects.requireNonNullElse(owner.avatarUrl(), ""),
                Objects.requireNonNullElse(owner.htmlUrl(), ""),
                userType != null ? userType.name() : null,
                null,
                null,
                null);
        return ownerAfterUpsert(nativeId, providerId);
    }

    private LongSupplier existingOwner(String login, long providerId, long userId) {
        return () -> {
            User owner = userRepository
                    .findByLoginAndProviderId(login, providerId)
                    .filter(user -> Objects.equals(user.getId(), userId))
                    .orElseThrow(() -> new IllegalStateException("The bootstrap owner changed during preparation"));
            requireNotErased(providerId, owner.getNativeId());
            return userId;
        };
    }

    /**
     * A bootstrap whose token belongs to an erased person fails before any write: the workspace would otherwise store
     * the person's profile again and make them its owner (#6185).
     */
    private void requireNotErased(long providerId, long nativeId) {
        if (erased.erased(providerId, nativeId))
            throw new IllegalStateException("The bootstrap token belongs to a person whose data was erased. Configure"
                    + " the token of another account.");
    }

    /**
     * The owner's row, found by the native ID that the upsert wrote. A login can belong to another row by then, and an
     * erased person's row holds a tombstone instead of the login (#6185).
     */
    private Long ownerAfterUpsert(long nativeId, long providerId) {
        return userRepository
                .findByNativeIdAndProviderId(nativeId, providerId)
                .map(User::getId)
                .orElseThrow(() -> new IllegalStateException("The bootstrap owner was not found after its upsert"));
    }
}
