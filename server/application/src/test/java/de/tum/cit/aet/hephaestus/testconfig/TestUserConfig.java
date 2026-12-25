package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration
@Profile("test")
public class TestUserConfig {

    @Bean
    public ApplicationRunner seedTestUsers(
            UserRepository userRepository,
            IdentityProviderRepository gitProviderRepository,
            AccountRepository accounts,
            IdentityRepository identities) {
        return args -> {
            // Two applications of one process start beside each other on one database, and each looks before it saves.
            synchronized (TestUserConfig.class) {
                IdentityProvider provider = IdentityProviderFixtures.provider(
                        gitProviderRepository, IdentityProviderType.GITHUB, "https://github.com");
                seed(userRepository, accounts, identities, "testuser", 1, provider);
                seed(userRepository, accounts, identities, "mentor", 2, provider);
                seed(userRepository, accounts, identities, "admin", 3, provider);
            }
        };
    }

    private void seed(
            UserRepository repo,
            AccountRepository accounts,
            IdentityRepository identities,
            String login,
            long userId,
            IdentityProvider provider) {
        var actor = TestUserFactory.ensureUser(repo, login, userId, provider);
        TestUserFactory.ensureAccountForUser(accounts, identities, actor);
    }
}
