package de.tum.cit.aet.hephaestus.operations.settings;

import de.tum.cit.aet.hephaestus.connections.egress.ProviderChangesQuery;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Not gated on the runtime role: every role builds {@code ProviderResourceRegistrations} and {@code GitLabWebhookService}
 * of Connections, and both ask this.
 */
@Component
@RequiredArgsConstructor
@WorkspaceAgnostic("Singleton instance-wide settings row: no tenant dimension exists")
class ProviderChangesAdapter implements ProviderChangesQuery {
    private final InstanceSettingsRepository settings;
    private final PublicApiUrls urls;

    @Override
    @Transactional(readOnly = true)
    public boolean providerChangesAllowed() {
        return settings.readProviderChanges()
                .map(row -> ProviderChangesState.of(row.getHeld(), row.getPublicAddress(), urls))
                .filter(state -> state == ProviderChangesState.ALLOWED)
                .isPresent();
    }
}
