package de.tum.cit.aet.hephaestus.accounts.identities;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class IdentityProviderQuery implements IdentityProviderLookup {
    private final IdentityProviderRepository providers;

    @Override
    public Optional<Provider> findById(long serverId) {
        return providers.findViewById(serverId);
    }

    @Override
    public Map<Long, Provider> requireByIds(Set<Long> serverIds) {
        if (serverIds.isEmpty()) return Map.of();
        var found = providers.findViewsByIdIn(serverIds).stream()
                .collect(Collectors.toUnmodifiableMap(Provider::id, Function.identity()));
        if (!found.keySet().equals(serverIds)) throw new IllegalStateException("A referenced provider is missing");
        return found;
    }

    @Override
    public Optional<Provider> findByOrigin(IdentityProviderType type, String origin) {
        if (type.sourceOrigin(origin).isEmpty()) return Optional.empty();
        return providers.findViewByTypeAndServerUrl(type, origin);
    }

    @Override
    public Optional<Long> findId(IdentityProviderType type, String serverUrl) {
        return providers.findViewByTypeAndServerUrl(type, serverUrl).map(Provider::id);
    }

    @Override
    public List<Long> findIdsByType(IdentityProviderType type) {
        return providers.findIdsByType(type);
    }
}
