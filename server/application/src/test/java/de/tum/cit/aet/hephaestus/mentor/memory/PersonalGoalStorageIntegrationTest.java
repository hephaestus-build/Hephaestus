package de.tum.cit.aet.hephaestus.mentor.memory;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.AccountPurger;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountPersonalGoalExport;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class PersonalGoalStorageIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private AccountPurger purger;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private PersonalGoals goals;

    @Test
    void shouldRequireTheAccountOwnerEvenWithoutAWorkspace() {
        long owner =
                Objects.requireNonNull(accounts.save(new Account("Goal owner")).getId());
        long other = Objects.requireNonNull(
                accounts.save(new Account("Other account")).getId());
        String words = "Give specific review feedback.";
        var tx = new TransactionTemplate(transactions);
        tx.executeWithoutResult(status -> {
            owners.ofJob(owner);
            jdbc.update(
                    "INSERT INTO personal_goal (account_id, goal_id, words, revision) VALUES (?, ?, ?, 1)",
                    owner,
                    UUID.randomUUID(),
                    words);
        });

        assertThat(jdbc.queryForList("SELECT words FROM personal_goal WHERE account_id = ?", String.class, owner))
                .isEmpty();
        var denied = tx.execute(status -> {
            owners.ofJob(other);
            assertThat(jdbc.update("UPDATE personal_goal SET words = 'Other' WHERE account_id = ?", owner))
                    .isZero();
            return jdbc.queryForList("SELECT words FROM personal_goal WHERE account_id = ?", String.class, owner);
        });
        assertThat(denied).isEmpty();
        var allowed = tx.execute(status -> {
            owners.ofJob(owner);
            return jdbc.queryForList("SELECT words FROM personal_goal WHERE account_id = ?", String.class, owner);
        });
        assertThat(allowed).containsExactly(words);
    }

    @Test
    void shouldKeepTheGoalAndGiveItToNoOtherWorkspaceWhenItsWorkspaceIsPurged() {
        Account account = accounts.save(new Account("Goal owner"));
        long owner = Objects.requireNonNull(account.getId());
        // The person-data write fence admits a conversation only for an account with an identity.
        var identity = new Identity();
        identity.setAccount(account);
        identity.setProviderId(Objects.requireNonNull(
                IdentityProviderFixtures.gitHub(providers).getId()));
        identity.setProviderUserKey(UUID.randomUUID().toString());
        identities.save(identity);
        String words = "Give specific review feedback.";
        var tx = new TransactionTemplate(transactions);
        var workspace = workspaces.save(TestEntities.activeWorkspace("goal-purge"));
        long purged = Objects.requireNonNull(workspace.getId());
        long other = Objects.requireNonNull(
                workspaces.save(TestEntities.activeWorkspace("goal-other")).getId());
        tx.executeWithoutResult(status -> {
            owners.ofJob(owner);
            jdbc.update(
                    "INSERT INTO personal_goal (account_id, goal_id, words, revision, workspace_id, workspace_revision)"
                            + " VALUES (?, ?, ?, 1, ?, 1)",
                    owner,
                    UUID.randomUUID(),
                    words,
                    purged);
            assertThat(goals.goalForAnswer(owner, purged))
                    .hasValueSatisfying(goal -> assertThat(goal.words()).isEqualTo(words));
            assertThat(goals.goalForAnswer(owner, other)).isEmpty();
        });
        var conversation = conversations.findOrCreateMain(Objects.requireNonNull(workspace.getId()), owner);

        lifecycle.purgeWorkspace(workspace.getWorkspaceSlug());

        assertThat(jdbc.queryForList("SELECT id FROM conversation WHERE id = ?", UUID.class, conversation.getId()))
                .isEmpty();
        var kept = tx.execute(status -> {
            owners.ofJob(owner);
            return jdbc.queryForList("SELECT words FROM personal_goal WHERE account_id = ?", String.class, owner);
        });
        assertThat(kept).containsExactly(words);
        tx.executeWithoutResult(status -> {
            owners.ofJob(owner);
            assertThat(goals.goalForAnswer(owner, other)).isEmpty();
            // The export keeps the words, and names no workspace that is gone.
            assertThat(goals.goalForExport(owner)).isEqualTo(new AccountPersonalGoalExport.Goal(words, null));
        });
    }

    /** The previous release writes only the words and the revision, and its page says that no answer uses them. */
    @Test
    void shouldGiveNoAnswerTheWordsThatThePreviousReleaseSavedOverAChosenWorkspace() {
        long owner =
                Objects.requireNonNull(accounts.save(new Account("Goal owner")).getId());
        long chosen = Objects.requireNonNull(
                workspaces.save(TestEntities.activeWorkspace("goal-chosen")).getId());
        var tx = new TransactionTemplate(transactions);
        tx.executeWithoutResult(status -> {
            owners.ofJob(owner);
            jdbc.update(
                    "INSERT INTO personal_goal (account_id, goal_id, words, revision, workspace_id, workspace_revision)"
                            + " VALUES (?, ?, 'Ask earlier', 3, ?, 3)",
                    owner,
                    UUID.randomUUID(),
                    chosen);
        });
        tx.executeWithoutResult(status -> {
            owners.ofJob(owner);
            assertThat(goals.goalForAnswer(owner, chosen)).isPresent();
        });

        tx.executeWithoutResult(status -> {
            owners.ofJob(owner);
            jdbc.update("UPDATE personal_goal SET words = 'Written there', revision = 4 WHERE account_id = ?", owner);
        });

        tx.executeWithoutResult(status -> {
            owners.ofJob(owner);
            assertThat(goals.goalForAnswer(owner, chosen)).isEmpty();
            assertThat(goals.goalForExport(owner)).isEqualTo(new AccountPersonalGoalExport.Goal("Written there", null));
        });
    }

    @Test
    void shouldEraseTheGoalDuringTheExistingAccountPurge() {
        long owner = Objects.requireNonNull(
                accounts.save(new Account("Goal owner for erasure")).getId());
        var tx = new TransactionTemplate(transactions);
        tx.executeWithoutResult(status -> {
            owners.ofJob(owner);
            jdbc.update(
                    "INSERT INTO personal_goal (account_id, goal_id, words, revision) VALUES (?, ?, ?, 1)",
                    owner,
                    UUID.randomUUID(),
                    "Give specific review feedback.");
        });

        jdbc.update("UPDATE account SET status = 'DELETING', deleted_at = CURRENT_TIMESTAMP WHERE id = ?", owner);
        tx.executeWithoutResult(status -> purger.purgeInCurrentTransaction(owner));

        tx.executeWithoutResult(status -> {
            owners.ofJob(owner);
            assertThat(jdbc.queryForList("SELECT revision FROM personal_goal WHERE account_id = ?", Long.class, owner))
                    .isEmpty();
        });
    }
}
