package de.tum.cit.aet.hephaestus.accounts.identities.provider;

import de.tum.cit.aet.hephaestus.accounts.identities.apps.WebhookRegistrations;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
class WebhookRegistrationLookup implements WebhookRegistrations {
    private final JdbcClient jdbc;
    private final SystemSecrets secrets;

    @Override
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public Optional<Registration> find(UUID appId) {
        jdbc.sql("SELECT set_config('hephaestus.webhook_registration', 'on', true)")
                .query(String.class)
                .single();
        return jdbc.sql("SELECT native_app_id, signing_secret FROM public.webhook_registration(?)")
                .param(appId)
                .query((row, index) -> new Registration(
                        appId,
                        Objects.requireNonNull(row.getString("native_app_id")),
                        secrets.openText(
                                Objects.requireNonNull(row.getString("signing_secret")),
                                IntegrationApp.signingBinding(appId))))
                .optional();
    }
}
