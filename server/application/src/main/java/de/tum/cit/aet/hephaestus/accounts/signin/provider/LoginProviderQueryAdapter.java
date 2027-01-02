package de.tum.cit.aet.hephaestus.accounts.signin.provider;

import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.signin.spi.LoginProviderQuery;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class LoginProviderQueryAdapter implements LoginProviderQuery {
    private final LoginProviderService providers;
    private final LoginProviderRepository storedProviders;

    @Override
    @Transactional(readOnly = true)
    public List<Provider> enabledProviders() {
        return providers.listEnabled().stream()
                .map(provider -> new Provider(
                        provider.getRegistrationId(),
                        provider.getDisplayName(),
                        provider.getType().name(),
                        provider.getBaseUrl()))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasStoredProvider() {
        return storedProviders.count() > 0;
    }
}
