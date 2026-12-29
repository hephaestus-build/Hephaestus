package de.tum.cit.aet.hephaestus.accounts.identity;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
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
    public Optional<Provider> findById(long providerId) {
        return providers.findViewById(providerId);
    }

    @Override
    public Map<Long, Provider> requireByIds(Set<Long> providerIds) {
        if (providerIds.isEmpty()) return Map.of();
        var found = providers.findViewsByIdIn(providerIds).stream()
                .collect(Collectors.toUnmodifiableMap(Provider::id, Function.identity()));
        if (!found.keySet().equals(providerIds)) throw new IllegalStateException("A referenced provider is missing");
        return found;
    }

    @Override
    public Optional<Provider> findByOrigin(IdentityProviderType type, String origin) {
        if (type.sourceOrigin(origin).isEmpty()) return Optional.empty();
        // Retained provider namespaces may spell the same exact origin differently.
        return providers
                .findViewByTypeAndServerUrl(type, origin)
                .or(() -> providers.findViewsByType(type).stream()
                        .filter(provider ->
                                type.sourceOrigin(provider.serverUrl()).equals(Optional.of(origin)))
                        .findFirst());
    }

    @Override
    public List<Provider> atOrigins(IdentityProviderType type, Set<String> origins) {
        if (origins.isEmpty()) return List.of();
        return providers.findViewsByType(type).stream()
                .filter(row -> type.sourceOrigin(row.serverUrl())
                        .filter(origins::contains)
                        .isPresent())
                .toList();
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
