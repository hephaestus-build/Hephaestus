package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry.ActorProfile;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.workspace.ScmMemberRepository;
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
    void shouldResolveOnlyCurrentMembersWithAnEnabledLinkInTheSelectedWorkspace() {
        var owner = persistUser("current-owner");
        var workspace = createWorkspace("current-links", "Current links", "current-links", AccountType.ORG, owner);
        var visible = persistUser("current-member");
        var hidden = persistUser("current-hidden");
        var former = persistUser("former-hidden");
        var disabled = persistUser("disabled-link");
        var other = persistUser("other-workspace");
        ensureMembership(workspace, visible, Membership.WorkspaceRole.MEMBER);
        var concealed = ensureMembership(workspace, hidden, Membership.WorkspaceRole.MEMBER);
        concealed.setHidden(true);
        var left = ensureMembership(workspace, former, Membership.WorkspaceRole.MEMBER);
        left.setHidden(true);
        left.setLeftAt(left.getJoinedAt());
        workspaceMembershipRepository.saveAllAndFlush(List.of(concealed, left));
        ensureMembership(workspace, disabled, Membership.WorkspaceRole.MEMBER);
        var link = identities.findActiveByAccountId(accountId(disabled)).getFirst();
        link.setDisabledAt(Instant.now());
        identities.saveAndFlush(link);
        createWorkspace("other-links", "Other links", "other-links", AccountType.ORG, other);

        long id = Objects.requireNonNull(workspace.getId());
        var page = reads.measure(() -> members.currentMembers(id, null, null));
        assertThat(page.cost().statements()).isOne();
        assertThat(page.value())
                .extracting(ScmMemberRepository.Member::getUserId, ScmMemberRepository.Member::getHidden)
                .containsExactlyInAnyOrder(
                        tuple(owner.getId(), false), tuple(visible.getId(), false), tuple(hidden.getId(), true));
        assertThat(members.findHiddenUserIdsByWorkspaceId(id))
                .containsExactlyInAnyOrder(hidden.getId(), former.getId());
        var byLogin = reads.measure(() -> members.findMemberByLogin(id, "CURRENT-MEMBER", visible.getProviderId()));
        assertThat(byLogin.value()).map(User::getId).contains(visible.getId());
        assertThat(byLogin.cost().statements()).isEqualTo(2);
        var teamFetch = byLogin.sql().stream()
                .filter(sql -> sql.contains("team_membership"))
                .toList();
        assertThat(teamFetch).hasSize(1);
        assertThat(plans.fullScans(teamFetch)).isEmpty();
        assertThat(members.findMemberByLogin(
                        id,
                        "current-member",
                        Objects.requireNonNull(ensureGitLabProvider().getId())))
                .isEmpty();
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
        assertThat(read.cost().statements()).isEqualTo(1);
        assertThat(plans.fullScans(read.sql())).isEmpty();
    }

    @Test
    void shouldResolveOnlyTheUserOfTheLinkedServerWhenAnotherServerOfTheSameTypeHasTheSameNumber() {
        User linked = gitLabUser("actors-own-server");
        var otherServer = gitProviderRepository.save(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.actors.example.test"));
        User stranger = persistUser("actors-other-server");
        stranger.setProviderId(Objects.requireNonNull(otherServer.getId()));
        stranger.setNativeId(linked.getNativeId());
        userRepository.save(stranger);
        Account account = persistAccount("actors-one-server");
        link(account, linked, "", null);
        Account both = persistAccount("actors-two-servers");
        User own = gitLabUser("actors-both-first");
        User ownElsewhere = persistUser("actors-both-second");
        ownElsewhere.setProviderId(Objects.requireNonNull(otherServer.getId()));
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
        User bot = persistUser("actors-bot");
        bot.setType(User.Type.BOT);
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
