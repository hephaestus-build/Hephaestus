package de.tum.cit.aet.hephaestus.testconfig;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.UserRepository;
import java.util.Objects;

public final class TestUserFactory {

    private TestUserFactory() {}

    public static User ensureUser(
            FixtureSql fixtures, UserRepository repository, String login, long fallbackId, IdentityProvider provider) {
        return fixtures.read(jdbc -> ensureUser(repository, login, fallbackId, provider));
    }

    public static void ensureAccountForUser(
            FixtureSql fixtures, AccountRepository accounts, IdentityRepository identities, User actor) {
        fixtures.write(jdbc -> ensureAccountForUser(accounts, identities, actor));
    }

    static User ensureUser(UserRepository repository, String login, long fallbackId, IdentityProvider provider) {
        Long serverId = provider.getId();
        assertNotNull(serverId);
        return repository
                .findByLoginAndServerId(login, serverId)
                .orElseGet(() -> repository.save(createUser(fallbackId, login, provider)));
    }

    /** Creates an active identity during setup; disabled links are not reactivated. */
    static void ensureAccountForUser(AccountRepository accounts, IdentityRepository identities, User actor) {
        Long serverId = actor.getServerId();
        assertNotNull(serverId);
        String subject = actor.getNativeId().toString();
        if (identities.findActiveByProviderSubject(serverId, subject, null).isPresent()) {
            return;
        }
        var account = new Account(actor.getLogin());
        if ("admin".equals(actor.getLogin())) {
            account.setAppRole(Account.AppRole.APP_ADMIN);
        }
        account = accounts.saveAndFlush(account);
        var link = new Identity();
        link.setAccount(account);
        link.setServerId(serverId);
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
        user.setServerId(Objects.requireNonNull(provider.getId()));
        return user;
    }
}
