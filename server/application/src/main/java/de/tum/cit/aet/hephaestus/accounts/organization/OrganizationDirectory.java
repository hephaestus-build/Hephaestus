package de.tum.cit.aet.hephaestus.accounts.organization;

import de.tum.cit.aet.hephaestus.accounts.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProviderService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.InstallationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import java.util.Locale;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The directory is read before a transaction can have an organization. */
@Component
@Profile("!specs & !cds-training")
@ConditionalOnServerRole
@Order(Ordered.HIGHEST_PRECEDENCE)
@RequiredArgsConstructor
class OrganizationDirectory implements ApplicationRunner {
    private final JdbcClient jdbc;
    private final AuthProperties auth;
    private final LoginProviderService signIn;

    @InstallationJob("Installation setup creates the first host before the first sign-in.")
    @EventListener(ApplicationReadyEvent.class)
    public void seedSignIn() {
        String host = auth.issuer().getHost().toLowerCase(Locale.ROOT);
        active(host).filter(OrganizationContext::first).orElseThrow().bind().run(signIn::seedFromEnvOnStartup);
    }

    @Override
    @Transactional
    public void run(ApplicationArguments arguments) {
        String host = auth.issuer().getHost().toLowerCase(Locale.ROOT);
        if (!OrganizationContext.validHost(host)) throw new IllegalStateException("Invalid issuer host");
        jdbc.sql("""
                INSERT INTO organization (host, name, first_organization)
                VALUES (:host, :host, true)
                ON CONFLICT (first_organization) WHERE first_organization DO NOTHING
                """).param("host", host).update();
        if (active(host).filter(OrganizationContext::first).isEmpty()) {
            throw new IllegalStateException("The issuer host must match the first organization");
        }
    }

    Optional<OrganizationContext> active(String host) {
        return forRequest(host).filter(context -> !context.suspended());
    }

    Optional<OrganizationContext> forRequest(String host) {
        return jdbc.sql("SELECT id, host, first_organization, state FROM organization WHERE host = ?")
                .param(host)
                .query((row, index) -> new OrganizationContext(
                        row.getLong("id"),
                        row.getString("host"),
                        row.getBoolean("first_organization"),
                        !"ACTIVE".equals(row.getString("state"))))
                .optional();
    }
}
