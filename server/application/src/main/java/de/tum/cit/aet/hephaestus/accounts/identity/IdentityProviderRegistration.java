package de.tum.cit.aet.hephaestus.accounts.identity;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonProviderInstanceRegistered;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class IdentityProviderRegistration implements IdentityProviderLookup.Registration {
    private final IdentityProviderRepository providers;
    private final PersonDataCopyFence copies;
    private final ApplicationEventPublisher events;

    @Override
    public void ensureSource(PersonSourceNamespace namespace) {
        String serverUrl = namespace.serverUrl();
        // Retain the source's URL spelling. Resolver alias closure supplies the canonical comparison;
        // source SQL can then bind the exact connection without a second URL parser in PostgreSQL.
        copies.holdForCapture();
        requireValidServer(IdentityProviderType.valueOf(namespace.providerType()), serverUrl);
        providers.registerSourceInstance(namespace.providerType(), serverUrl);
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.valueOf(namespace.providerType()), serverUrl)
                .orElseThrow(() -> new IllegalStateException("The source namespace was not registered"));
        registered(Objects.requireNonNull(provider.getId()));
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
        return registered(Objects.requireNonNull(
                providers.findByTypeAndServerUrl(type, serverUrl).orElseThrow().getId()));
    }

    /** Creates a mirror's provider reference data in the caller's transaction. */
    @Override
    public long createIdentityProvider(IdentityProviderType type, String serverUrl) {
        copies.holdForCapture();
        requireValidServer(type, serverUrl);
        return registered(Objects.requireNonNull(
                providers.save(new IdentityProvider(type, serverUrl)).getId()));
    }

    private void requireValidServer(IdentityProviderType type, String serverUrl) {
        var origin = type.sourceOrigin(serverUrl);
        if (origin.isEmpty()) throw new IllegalArgumentException("The provider requires a valid server address.");
        // Do not create a second identity at the root if an older install stored a path on this host.
        for (var existing : providers.findViewsByType(type)) {
            if (type.sourceOrigin(existing.serverUrl()).isEmpty()
                    && ScmOrigin.of(existing.serverUrl()).equals(origin)) {
                throw new IllegalStateException("Check the stored provider address before registering this origin.");
            }
        }
    }

    /**
     * Every new provider row inherits the restrictions of its equivalent rows before its ID is usable (#6185). The
     * copy fence was taken before the insert, so an erasure that copies its restriction to the existing aliases and
     * this registration cannot miss each other.
     */
    private long registered(long providerId) {
        events.publishEvent(new PersonProviderInstanceRegistered(providerId));
        return providerId;
    }
}
