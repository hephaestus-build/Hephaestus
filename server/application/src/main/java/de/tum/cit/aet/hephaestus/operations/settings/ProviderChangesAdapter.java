package de.tum.cit.aet.hephaestus.operations.settings;

import de.tum.cit.aet.hephaestus.connections.egress.InstallationWebhooks;
import de.tum.cit.aet.hephaestus.connections.egress.ProviderChangesQuery;
import de.tum.cit.aet.hephaestus.operations.settings.InstanceSettingsRepository.ProviderChanges;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Not gated on the runtime role: every role builds {@code ProviderResourceRegistrations} and {@code GitLabWebhookService}
 * of Connections, and both ask this.
 */
@Component
@RequiredArgsConstructor
@WorkspaceAgnostic("Singleton instance-wide settings row: no tenant dimension exists")
class ProviderChangesAdapter implements ProviderChangesQuery, InstallationWebhooks {
    private static final Logger log = LoggerFactory.getLogger(ProviderChangesAdapter.class);

    private final InstanceSettingsRepository settings;
    private final PublicApiUrls urls;

    @Override
    @Transactional(readOnly = true)
    public boolean providerChangesAllowed() {
        return settings.readProviderChanges().filter(this::allowed).isPresent();
    }

    @Override
    @Transactional(readOnly = true)
    public boolean recognizes(@Nullable String url) {
        if (urls.hasOwnOrigin(url)) return true;
        return ScmOrigin.of(url).isPresent()
                && settings.readProviderChanges()
                        .filter(ProviderChanges::getConfirmed)
                        .filter(this::allowed)
                        .isPresent();
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isRemovable(@Nullable String url) {
        if (urls.hasOwnOrigin(url)) return true;
        return ScmOrigin.of(url).isPresent()
                && settings.readProviderChanges()
                        .filter(ProviderChanges::getConfirmed)
                        .isPresent();
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isUndecided() {
        return settings.readProviderChanges()
                .filter(row -> stateOf(row) == ProviderChangesState.ADDRESS_UNKNOWN)
                .isPresent();
    }

    @Override
    @Transactional
    public void decideBy(@Nullable String url) {
        ScmOrigin.of(url)
                .filter(address -> settings.storePublicAddressIfMissing(address) == 1)
                .ifPresent(address -> log.atInfo()
                        .addKeyValue("event.name", "instance.public_address.stored")
                        .addKeyValue("server.address", address)
                        .log("Stored the public address of a recorded webhook"));
    }

    private boolean allowed(ProviderChanges row) {
        return stateOf(row) == ProviderChangesState.ALLOWED;
    }

    private ProviderChangesState stateOf(ProviderChanges row) {
        return ProviderChangesState.of(row.getHeld(), row.getPublicAddress(), urls);
    }
}
