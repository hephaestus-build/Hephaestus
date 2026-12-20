package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.List;
import java.util.Optional;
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
    public Optional<Provider> findByOrigin(IdentityProviderType type, String origin) {
        // Retained provider namespaces may spell the same exact origin differently.
        return providers
                .findViewByTypeAndServerUrl(type, origin)
                .or(() -> providers.findViewsByType(type).stream()
                        .filter(provider -> ScmOrigin.of(provider.serverUrl()).equals(Optional.of(origin)))
                        .findFirst());
    }

    @Override
    public Optional<Long> findId(IdentityProviderType type, String serverUrl) {
        return providers.findViewByTypeAndServerUrl(type, serverUrl).map(Provider::id);
    }

    @Override
    public List<Provider> findByType(IdentityProviderType type) {
        return providers.findViewsByType(type);
    }
}
