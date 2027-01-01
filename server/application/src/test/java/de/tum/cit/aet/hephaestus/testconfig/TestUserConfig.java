package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import java.util.Objects;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration
@Profile("test")
@ConditionalOnServerRole
public class TestUserConfig {

    @Bean
    public ApplicationRunner seedTestUsers(
            ProviderUserRepository userRepository,
            IdentityProviderRepository gitProviderRepository,
            AccountRepository accounts,
            IdentityRepository identities,
            JdbcTemplate jdbc,
            PlatformTransactionManager transactions) {
        return args -> {
            firstOrganization(jdbc)
                    .bind()
                    .run(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                        IdentityProvider provider = gitProviderRepository
                                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                                .orElseGet(() -> gitProviderRepository.save(
                                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
                        seed(userRepository, accounts, identities, "testuser", 1, provider);
                        seed(userRepository, accounts, identities, "mentor", 2, provider);
                        seed(userRepository, accounts, identities, "admin", 3, provider);
                    }));
        };
    }

    static OrganizationContext firstOrganization(JdbcTemplate jdbc) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id, host FROM organization WHERE first_organization",
                (row, index) -> new OrganizationContext(
                        row.getLong("id"), Objects.requireNonNull(row.getString("host")), true)));
    }

    private void seed(
            ProviderUserRepository repo,
            AccountRepository accounts,
            IdentityRepository identities,
            String login,
            long userId,
            IdentityProvider provider) {
        var actor = TestUserFactory.ensureUser(repo, login, userId, provider);
        TestUserFactory.ensureAccountForUser(accounts, identities, actor);
    }
}
