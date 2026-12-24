package de.tum.cit.aet.hephaestus.testconfig;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import java.util.Objects;

public final class TestUserFactory {

    private TestUserFactory() {}

    public static User ensureUser(UserRepository repository, String login, long fallbackId) {
        return repository.findByLogin(login).orElseGet(() -> repository.save(createUser(fallbackId, login)));
    }

    public static User ensureUser(UserRepository repository, String login, long fallbackId, IdentityProvider provider) {
        Long providerId = provider.getId();
        assertNotNull(providerId);
        return repository
                .findByLoginAndProviderId(login, providerId)
                .orElseGet(() -> repository.save(createUser(fallbackId, login, provider)));
    }

    /** Creates an active identity during setup; disabled links are not reactivated. */
    public static void ensureAccountForUser(AccountRepository accounts, IdentityRepository identities, User actor) {
        ensureAccountForUser(
                accounts,
                identities,
                actor,
                "admin".equals(actor.getLogin()) ? Account.AppRole.APP_ADMIN : Account.AppRole.USER);
    }

    public static void ensureAccountForUser(
            AccountRepository accounts, IdentityRepository identities, User actor, Account.AppRole role) {
        Long providerId = actor.getProviderId();
        assertNotNull(providerId);
        String subject = actor.getNativeId().toString();
        if (identities.findActiveByProviderSubject(providerId, subject, null).isPresent()) {
            return;
        }
        var account = new Account(actor.getLogin());
        account.setAppRole(role);
        account = accounts.saveAndFlush(account);
        var link = new Identity();
        link.setAccount(account);
        link.setProviderId(providerId);
        link.setProviderUserKey(subject);
        identities.saveAndFlush(link);
    }

    public static User createUser(long id, String login) {
        User user = new User();
        user.setNativeId(id);
        user.setLogin(login);
        user.setName(login);
        user.setAvatarUrl("https://github.com/" + login + ".png");
        user.setHtmlUrl("https://github.com/" + login);
        user.setType(User.Type.USER);
        user.setEmail(login + "@example.com");
        return user;
    }

    public static User createUser(long id, String login, IdentityProvider provider) {
        User user = createUser(id, login);
        user.setProviderId(Objects.requireNonNull(provider.getId()));
        return user;
    }
}
