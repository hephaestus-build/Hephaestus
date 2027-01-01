package de.tum.cit.aet.hephaestus.context.entities.actors.scm;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry.ActorProfile;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ScmIdentityLookup;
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
    private final ProviderUserRepository users;
    private final IdentityProviderLookup providers;

    @Override
    public Map<Long, ActorProfile> actors(Collection<Long> actorIds) {
        if (actorIds.isEmpty()) return Map.of();
        var rows = users.findAllById(actorIds);
        var instances = providers.requireByIds(
                rows.stream().map(ProviderUser::getServerId).collect(Collectors.toSet()));
        return rows.stream().collect(Collectors.toUnmodifiableMap(ProviderUser::getId, user -> {
            var provider = Objects.requireNonNull(instances.get(user.getServerId()));
            return new ActorProfile(
                    user.getId(),
                    user.getServerId(),
                    provider.type().name(),
                    provider.serverUrl(),
                    user.getProviderUserKey(),
                    user.getLogin(),
                    user.getName() == null ? user.getLogin() : user.getName(),
                    user.getType() == ProviderUser.Type.USER);
        }));
    }

    @Override
    public List<ActorProfile> accountActors(long accountId) {
        return users.findAccountActors(accountId);
    }

    @Override
    public List<UserProfile> profiles(Collection<Long> serverIds, Collection<Long> nativeIds) {
        return users.findIdentityProfiles(serverIds, nativeIds).stream()
                .map(user -> new UserProfile(
                        user.getId(),
                        user.getServerId(),
                        user.getNativeId(),
                        user.getLogin(),
                        user.getDisplayName(),
                        user.getAvatarUrl(),
                        user.getProfileUrl()))
                .toList();
    }
}
