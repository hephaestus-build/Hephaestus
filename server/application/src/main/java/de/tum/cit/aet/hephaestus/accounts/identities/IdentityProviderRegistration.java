package de.tum.cit.aet.hephaestus.accounts.identities;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class IdentityProviderRegistration implements IdentityProviderLookup.Registration {
    private final IdentityProviderRepository providers;
    private final PersonDataCopyFence copies;

    @Override
    public void ensureSource(PersonSourceNamespace namespace) {
        String serverUrl = namespace.serverUrl();
        copies.holdForCapture();
        requireValidServer(IdentityProviderType.valueOf(namespace.providerType()), serverUrl);
        providers.registerSourceInstance(namespace.providerType(), serverUrl);
        var _ = providers
                .findByTypeAndServerUrl(IdentityProviderType.valueOf(namespace.providerType()), serverUrl)
                .orElseThrow(() -> new IllegalStateException("The source namespace was not registered"));
    }

    /**
     * Registers login reference data in the resolver's independent transaction, which must commit
     * before account provisioning writes the identity foreign key.
     */
    @Override
    public long registerIdentityProvider(IdentityProviderType type, String serverUrl) {
        copies.holdForCapture();
        requireValidServer(type, serverUrl);
        providers.registerSourceInstance(type.name(), serverUrl);
        return Objects.requireNonNull(
                providers.findByTypeAndServerUrl(type, serverUrl).orElseThrow().getId());
    }

    /** Creates a mirror's provider reference data in the caller's transaction. */
    @Override
    public long createIdentityProvider(IdentityProviderType type, String serverUrl) {
        copies.holdForCapture();
        requireValidServer(type, serverUrl);
        return Objects.requireNonNull(
                providers.save(new IdentityProvider(type, serverUrl)).getId());
    }

    private void requireValidServer(IdentityProviderType type, String serverUrl) {
        var origin = type.sourceOrigin(serverUrl)
                .orElseThrow(() -> new IllegalArgumentException("The provider requires a valid server address."));
        // Do not create a second identity at the root if an older install stored a path on this host.
        for (var existing : providers.findViewsByType(type)) {
            if (type.conflictsWithOrigin(origin, existing.serverUrl())) {
                throw new IllegalStateException("Check the stored provider address before registering this origin.");
            }
        }
    }
}
