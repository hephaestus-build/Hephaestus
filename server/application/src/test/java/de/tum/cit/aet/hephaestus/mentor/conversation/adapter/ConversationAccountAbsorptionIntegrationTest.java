package de.tum.cit.aet.hephaestus.mentor.conversation.adapter;

import static de.tum.cit.aet.hephaestus.accounts.auth.oauth.VerifiedAccountClaimFixture.verifiedClaim;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.accounts.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAbsorption;
import de.tum.cit.aet.hephaestus.platform.events.EventPublicationStore;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Transactional
class ConversationAccountAbsorptionIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private PeopleRegistryService people;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationTurnRepository turnRepository;

    @Autowired
    private JdbcTemplate jdbc;

    private Workspace workspace(String name) {
        return workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                name + "-" + UUID.randomUUID().toString().substring(0, 8)));
    }

    private long claimedAccount(String name) {
        return account(name, Account.Status.ACTIVE, IdentityProviderType.GITHUB, "https://github.com", "");
    }

    private long unclaimedSlackAccount() {
        return account(
                "Slack developer", Account.Status.UNCLAIMED, IdentityProviderType.SLACK, "https://slack.com", "T1");
    }

    private long account(String name, Account.Status status, IdentityProviderType type, String serverUrl, String team) {
        var account = AccountFixtures.withStatus(name, status);
        account = accounts.save(account);
        var provider = providers
                .findByTypeAndServerUrl(type, serverUrl)
                .orElseGet(() -> providers.save(new IdentityProvider(type, serverUrl)));
        var identity = new Identity();
        identity.setAccount(account);
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey("U" + UUID.randomUUID().toString().substring(0, 8));
        identity.setProviderTeamId(team);
        identities.save(identity);
        return Objects.requireNonNull(account.getId());
    }

    private PersonIdentity identityOf(long accountId) {
        var identity = identities.findActiveByAccountId(accountId).getFirst();
        return PersonIdentity.of(identity.getProviderId(), identity.getProviderUserKey(), identity.getProviderTeamId());
    }

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private WorkspaceMemberships memberships;

    @Autowired
    private EventPublicationStore publications;

    @Autowired
    private MentorAbsorption absorption;

    @Test
    void shouldFenceBothAccountsInTheSourceWorkspacesUntilThePublicationCompletes() {
        var shared = workspace("absorb-shared");
        var former = workspace("absorb-left");
        var unrelated = workspace("absorb-other");
        long claimed = claimedAccount("Claimed developer");
        long unclaimed = unclaimedSlackAccount();
        member(shared, claimed);
        member(shared, unclaimed);
        member(former, unclaimed);
        jdbc.update(
                "UPDATE membership SET left_at = now() WHERE workspace_id = ? AND account_id = ?",
                former.getId(),
                unclaimed);
        var beans = new DefaultListableBeanFactory();
        var client = mock(RuntimeClient.class);
        beans.registerSingleton("runtime", client);
        var contributor =
                new MentorAbsorption(beans.getBeanProvider(RuntimeClient.class), memberships, publisher, publications);

        contributor.absorb(claimed, unclaimed);

        verifyNoInteractions(client);
        for (long workspace : List.of(shared.getId(), former.getId())) {
            for (long account : List.of(claimed, unclaimed)) {
                assertThatThrownBy(() -> absorption.check(workspace, account))
                        .isInstanceOfSatisfying(
                                ResponseStatusException.class,
                                failure ->
                                        assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
            }
        }
        absorption.check(shared.getId(), unclaimedSlackAccount());
        absorption.check(unrelated.getId(), claimed);
    }

    @Test
    void shouldRefuseToMoveASlackConversationWithoutItsOwnersVerifiedIdentity() {
        long claimed = claimedAccount("Claimed developer");
        long unclaimed = unclaimedSlackAccount();
        var other = identityOf(unclaimedSlackAccount());
        assertThatThrownBy(() -> people.absorbUnclaimed(verifiedClaim(claimed, unclaimed, other)))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void shouldPurgeTurnsBeforeTheirRunsAndKeepAnotherWorkspacesConversation() {
        Workspace purged = workspace("purge-turn");
        Workspace kept = workspace("keep-turn");
        long developer = claimedAccount("Developer");
        var purgedConversation = conversations.findOrCreateMain(purged.getId(), developer);
        var keptConversation = conversations.findOrCreateMain(kept.getId(), developer);
        var deletedTurn = ask(purged, purgedConversation, ConversationTurn.Surface.APP, "Remove this", null)
                .turn();
        var keptTurn = ask(kept, keptConversation, ConversationTurn.Surface.APP, "Keep this", null)
                .turn();
        turns.stop(purged.getId(), deletedTurn.getId());
        UUID deletedRun = deletedTurn.getRunId();
        turnRepository.flush();

        lifecycle.purgeWorkspace(purged.getWorkspaceSlug());

        assertThat(jdbc.queryForList("SELECT id FROM conversation_turn WHERE id = ?", UUID.class, deletedTurn.getId()))
                .isEmpty();
        assertThat(jdbc.queryForList("SELECT id FROM agent_run WHERE id = ?", UUID.class, deletedRun))
                .isEmpty();
        assertThat(jdbc.queryForList("SELECT id FROM conversation_turn WHERE id = ?", UUID.class, keptTurn.getId()))
                .containsExactly(keptTurn.getId());
        assertThat(jdbc.queryForList("SELECT id FROM agent_run WHERE id = ?", UUID.class, keptTurn.getRunId()))
                .containsExactly(keptTurn.getRunId());
    }

    private ConversationTurnService.Submission ask(
            Workspace workspace,
            Conversation conversation,
            ConversationTurn.Surface surface,
            String text,
            @Nullable String slackTs) {
        member(workspace, conversation.getAccountId());
        return turns.submit(
                workspace.getId(),
                conversation.getId(),
                new ConversationTurnService.Question(
                        surface, text, UUID.randomUUID().toString(), slackTs, null));
    }

    /** Only a member asks Hephaestus in a workspace. */
    private void member(Workspace workspace, long accountId) {
        jdbc.update(
                "INSERT INTO membership(workspace_id, account_id, role) VALUES (?, ?, 'MEMBER') ON CONFLICT DO NOTHING",
                workspace.getId(),
                accountId);
    }
}
