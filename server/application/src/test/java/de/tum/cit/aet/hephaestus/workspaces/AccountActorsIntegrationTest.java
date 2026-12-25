package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry.ActorProfile;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** An account's SCM actors come from its links in a fixed number of reads, whatever the number of links. */
class AccountActorsIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private GitProviderRegistry providers;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private SqlReadMeasurement reads;

    @Autowired
    private QueryPlans plans;

    @Test
    void shouldReadSeveralActorsAndTheirProviderInstancesInTheSameQueryCountAsOne() {
        var first = persistUser("batch-first");
        var second = gitLabUser("batch-second");
        var third = persistUser("batch-third");
        var one = reads.measure(() -> providers.actors(List.of(first.getId())));
        var several = reads.measure(() -> providers.actors(List.of(first.getId(), second.getId(), third.getId())));

        assertThat(one.value()).containsOnlyKeys(first.getId());
        assertThat(several.value()).containsOnlyKeys(first.getId(), second.getId(), third.getId());
        assertThat(Objects.requireNonNull(several.value().get(first.getId())).providerType())
                .isEqualTo("GITHUB");
        assertThat(Objects.requireNonNull(several.value().get(second.getId())).providerType())
                .isEqualTo("GITLAB");
        assertThat(several.cost().statements()).isEqualTo(one.cost().statements());
    }

    @Test
    void shouldResolveEnabledLinksInLinkOrderWhenTheAccountHasSeveral() {
        Account account = persistAccount("actors-owner");
        User gitlab = gitLabUser("actors-gitlab");
        User github = persistUser("actors-github");
        User disabled = persistUser("actors-disabled");
        link(account, disabled, "", Instant.now());
        link(account, gitlab, "", null);
        link(account, github, "", null);
        link(account, github, "T123", null);

        var read = reads.measure(() -> providers.accountActors(Objects.requireNonNull(account.getId())));

        assertThat(read.value()).extracting(ActorProfile::login).containsExactly("actors-gitlab", "actors-github");
        assertThat(read.value().getFirst().providerType()).isEqualTo("GITLAB");
        assertThat(read.value().getFirst().providerUserKey())
                .isEqualTo(gitlab.getNativeId().toString());
        // The links, the mirrored users and the provider instances.
        assertThat(read.cost().statements()).isEqualTo(3);
        assertThat(plans.fullScans(read.sql())).isEmpty();
    }

    /** Two links on two providers never name the user who has the number of one link at the provider of the other. */
    @Test
    void shouldResolveOnlyTheLinkedUsersWhenAnotherUserHasTheSameNumberAtTheOtherProvider() {
        Account account = persistAccount("actors-two-providers");
        User github = persistUser("actors-own-github");
        User gitlab = gitLabUser("actors-own-gitlab");
        User stranger = persistUser("actors-stranger");
        stranger.setNativeId(gitlab.getNativeId());
        userRepository.save(stranger);
        link(account, gitlab, "", null);
        link(account, github, "", null);

        assertThat(providers.accountActors(Objects.requireNonNull(account.getId())))
                .extracting(ActorProfile::login)
                .containsExactly("actors-own-gitlab", "actors-own-github");
    }

    @Test
    void shouldResolveNoActorWhenTheLinkIsABotOrHasNoNumericSubject() {
        User bot = persistUser("actors-bot");
        bot.setType(User.Type.BOT);
        userRepository.save(bot);
        Account botOwner = persistAccount("actors-bot-owner");
        link(botOwner, bot, "", null);
        Account textOwner = persistAccount("actors-text-owner");
        linkSubject(textOwner, Objects.requireNonNull(ensureGitHubProvider().getId()), "not-a-number");
        linkSubject(textOwner, Objects.requireNonNull(ensureGitHubProvider().getId()), "99999999999999999999");

        assertThat(providers.accountActors(Objects.requireNonNull(botOwner.getId())))
                .isEmpty();
        assertThat(providers.accountActors(Objects.requireNonNull(textOwner.getId())))
                .isEmpty();
    }

    private User gitLabUser(String login) {
        User user = persistUser(login);
        user.setProviderId(Objects.requireNonNull(ensureGitLabProvider().getId()));
        return userRepository.save(user);
    }

    private void link(Account account, User user, String providerTeamId, @Nullable Instant disabledAt) {
        Identity identity = new Identity();
        identity.setAccount(account);
        identity.setProviderId(user.getProviderId());
        identity.setProviderUserKey(user.getNativeId().toString());
        identity.setProviderTeamId(providerTeamId);
        identity.setDisabledAt(disabledAt);
        identities.saveAndFlush(identity);
    }

    private void linkSubject(Account account, long providerId, String subject) {
        Identity identity = new Identity();
        identity.setAccount(account);
        identity.setProviderId(providerId);
        identity.setProviderUserKey(subject);
        identities.saveAndFlush(identity);
    }
}
