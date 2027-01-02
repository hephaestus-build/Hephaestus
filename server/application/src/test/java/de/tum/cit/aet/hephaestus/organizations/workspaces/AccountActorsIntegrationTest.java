package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry.ActorProfile;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.ScmMemberRepository;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** An account's SCM actors come from one read of its links, whatever the number of links. */
class AccountActorsIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private ScmMemberRepository members;

    @Autowired
    private GitProviderRegistry providers;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private SqlReadMeasurement reads;

    @Autowired
    private QueryPlans plans;

    @Autowired
    private TransactionTemplate transactions;

    @Test
    void shouldFindWhomTheSelectedWorkspaceHidesAlsoAfterTheyLeft() {
        var owner = persistUser("current-owner");
        var workspace = createWorkspace("current-links", "Current links", "current-links", AccountType.ORG, owner);
        var visible = persistUser("current-member");
        var hidden = persistUser("current-hidden");
        var former = persistUser("former-hidden");
        var elsewhere = persistUser("other-hidden");
        var other = createWorkspace(
                "other-links", "Other links", "other-links", AccountType.ORG, persistUser("other-owner"));
        ensureMembership(workspace, visible, Membership.WorkspaceRole.MEMBER);
        var concealed = ensureMembership(workspace, hidden, Membership.WorkspaceRole.MEMBER);
        concealed.setHidden(true);
        var left = ensureMembership(workspace, former, Membership.WorkspaceRole.MEMBER);
        left.setHidden(true);
        left.setLeftAt(left.getJoinedAt());
        var foreign = ensureMembership(other, elsewhere, Membership.WorkspaceRole.MEMBER);
        foreign.setHidden(true);
        workspaceMembershipRepository.saveAllAndFlush(List.of(concealed, left, foreign));
        var sameKeyInATeam = TestUserFactory.createUser(hidden.getNativeId(), "team-hidden", ensureGitHubProvider());
        sameKeyInATeam.setProviderTeamId("team");
        userRepository.saveAndFlush(sameKeyInATeam);

        assertThat(members.findHiddenUserIdsByWorkspaceId(Objects.requireNonNull(workspace.getId())))
                .containsExactlyInAnyOrder(hidden.getId(), former.getId());
    }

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
        ProviderUser gitlab = gitLabUser("actors-gitlab");
        ProviderUser github = persistUser("actors-github");
        ProviderUser disabled = persistUser("actors-disabled");
        link(account, disabled, "", Instant.now());
        link(account, gitlab, "", null);
        link(account, github, "", null);
        link(account, github, "T123", null);

        var read = reads.measure(() -> providers.accountActors(Objects.requireNonNull(account.getId())));

        assertThat(read.value()).extracting(ActorProfile::login).containsExactly("actors-gitlab", "actors-github");
        assertThat(read.value().getFirst().providerType()).isEqualTo("GITLAB");
        assertThat(read.value().getFirst().providerUserKey())
                .isEqualTo(gitlab.getNativeId().toString());
        assertThat(read.cost().statements()).isEqualTo(1);
        assertThat(plans.fullScans(read.sql())).isEmpty();
    }

    @Test
    void shouldResolveOnlyTheUserOfTheLinkedServerWhenAnotherServerOfTheSameTypeHasTheSameNumber() {
        ProviderUser linked = gitLabUser("actors-own-server");
        var otherServer = gitProviderRepository.save(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.actors.example.test"));
        ProviderUser stranger = persistUser("actors-other-server");
        stranger.setServerId(Objects.requireNonNull(otherServer.getId()));
        stranger.setNativeId(linked.getNativeId());
        userRepository.save(stranger);
        Account account = persistAccount("actors-one-server");
        link(account, linked, "", null);
        Account both = persistAccount("actors-two-servers");
        ProviderUser own = gitLabUser("actors-both-first");
        ProviderUser ownElsewhere = persistUser("actors-both-second");
        ownElsewhere.setServerId(Objects.requireNonNull(otherServer.getId()));
        userRepository.save(ownElsewhere);
        link(both, own, "", null);
        link(both, ownElsewhere, "", null);

        assertThat(providers.accountActors(Objects.requireNonNull(account.getId())))
                .extracting(ActorProfile::login, ActorProfile::serverUrl)
                .containsExactly(tuple("actors-own-server", "https://gitlab.com"));
        assertThat(providers.accountActors(Objects.requireNonNull(both.getId())))
                .extracting(ActorProfile::login, ActorProfile::serverUrl)
                .containsExactly(
                        tuple("actors-both-first", "https://gitlab.com"),
                        tuple("actors-both-second", "https://gitlab.actors.example.test"));
    }

    @Test
    void shouldSeeALinkThatTheSameTransactionRemovedOrMadeAgain() {
        Account account = persistAccount("actors-same-transaction");
        link(account, persistUser("actors-changed"), "", null);
        long accountId = Objects.requireNonNull(account.getId());

        transactions.executeWithoutResult(status -> {
            Identity link = identities.findActiveByAccountId(accountId).getFirst();

            link.setDisabledAt(Instant.now());
            assertThat(providers.accountActors(accountId)).isEmpty();

            link.setDisabledAt(null);
            assertThat(providers.accountActors(accountId))
                    .extracting(ActorProfile::login)
                    .containsExactly("actors-changed");
        });
    }

    @Test
    void shouldResolveNoActorWhenTheLinkIsABotOrHasNoNumericSubject() {
        ProviderUser bot = persistUser("actors-bot");
        bot.setType(ProviderUser.Type.BOT);
        userRepository.save(bot);
        Account botOwner = persistAccount("actors-bot-owner");
        link(botOwner, bot, "", null);
        Account textOwner = persistAccount("actors-text-owner");
        linkSubject(textOwner, Objects.requireNonNull(ensureGitHubProvider().getId()), "not-a-number");

        assertThat(providers.accountActors(Objects.requireNonNull(botOwner.getId())))
                .isEmpty();
        assertThat(providers.accountActors(Objects.requireNonNull(textOwner.getId())))
                .isEmpty();
    }

    private ProviderUser gitLabUser(String login) {
        ProviderUser user = persistUser(login);
        user.setServerId(Objects.requireNonNull(ensureGitLabProvider().getId()));
        return userRepository.save(user);
    }

    private void link(Account account, ProviderUser user, String providerTeamId, @Nullable Instant disabledAt) {
        Identity identity = new Identity();
        identity.setAccount(account);
        identity.setServerId(user.getServerId());
        identity.setProviderUserKey(user.getNativeId().toString());
        identity.setProviderTeamId(providerTeamId);
        identity.setDisabledAt(disabledAt);
        identities.saveAndFlush(identity);
    }

    private void linkSubject(Account account, long serverId, String subject) {
        Identity identity = new Identity();
        identity.setAccount(account);
        identity.setServerId(serverId);
        identity.setProviderUserKey(subject);
        identities.saveAndFlush(identity);
    }
}
