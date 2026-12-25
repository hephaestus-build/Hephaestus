package de.tum.cit.aet.hephaestus.work.scm.domain.user;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry.ActorProfile;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.ScmIdentityLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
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
        return toActors(users.findAllById(actorIds)).stream()
                .collect(Collectors.toUnmodifiableMap(ActorProfile::actorId, Function.identity()));
    }

    @Override
    public List<ActorProfile> humanActors(Collection<Long> providerIds, Collection<Long> nativeIds) {
        if (providerIds.isEmpty() || nativeIds.isEmpty()) return List.of();
        return toActors(users.findHumansByProviderIdsAndNativeIds(providerIds, nativeIds));
    }

    private List<ActorProfile> toActors(List<User> rows) {
        var instances =
                providers.requireByIds(rows.stream().map(User::getProviderId).collect(Collectors.toSet()));
        return rows.stream()
                .map(user -> {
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
                })
                .toList();
    }

    @Override
    public List<UserProfile> profiles(Collection<Long> providerIds, Collection<Long> nativeIds) {
        return users.findIdentityProfiles(providerIds, nativeIds).stream()
                .map(user -> new UserProfile(
                        user.getProviderId(),
                        user.getNativeId(),
                        user.getLogin(),
                        user.getDisplayName(),
                        user.getAvatarUrl(),
                        user.getProfileUrl()))
                .toList();
    }
}
