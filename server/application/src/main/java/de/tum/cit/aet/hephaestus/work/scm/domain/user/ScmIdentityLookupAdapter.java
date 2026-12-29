package de.tum.cit.aet.hephaestus.work.scm.domain.user;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry.ActorProfile;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.ScmIdentityLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ScmIdentityLookupAdapter implements ScmIdentityLookup {
    private final UserRepository users;
    private final IdentityProviderLookup providers;

    @Override
    public Map<Long, ActorProfile> actors(Collection<Long> actorIds) {
        if (actorIds.isEmpty()) return Map.of();
        var rows = users.findAllById(actorIds);
        var instances =
                providers.requireByIds(rows.stream().map(User::getProviderId).collect(Collectors.toSet()));
        return rows.stream().collect(Collectors.toUnmodifiableMap(User::getId, user -> {
            var provider = Objects.requireNonNull(instances.get(user.getProviderId()));
            return new ActorProfile(
                    user.getId(),
                    user.getProviderId(),
                    provider.type().name(),
                    provider.serverUrl(),
                    Long.toString(user.getNativeId()),
                    user.getLogin(),
                    user.getName() == null ? user.getLogin() : user.getName(),
                    user.getType() == User.Type.USER);
        }));
    }

    @Override
    public List<ActorProfile> accountActors(long accountId) {
        return users.findAccountActors(accountId);
    }

    @Override
    public List<UserProfile> profiles(Collection<Long> providerIds, Collection<Long> nativeIds) {
        return users.findIdentityProfiles(providerIds, nativeIds).stream()
                .map(user -> new UserProfile(
                        user.getId(),
                        user.getProviderId(),
                        user.getNativeId(),
                        user.getLogin(),
                        user.getDisplayName(),
                        user.getAvatarUrl(),
                        user.getProfileUrl()))
                .toList();
    }
}
