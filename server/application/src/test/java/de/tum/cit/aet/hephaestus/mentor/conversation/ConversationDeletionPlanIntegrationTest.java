package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The deletion of a long conversation while the planner statistics describe a ledger that looked different. */
class ConversationDeletionPlanIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationDeletions deletions;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final JdbcTemplate schemaOwner = PostgreSQLTestContainer.ownerJdbc();

    /**
     * Retention can leave statistics that say no entry holds words and none is an answer (#5784). If PostgreSQL
     * last analyzed conversations before that workspace had one, it also expects the join on workspace and
     * conversation to match almost nothing. Scanning the batch once per matching entry then exceeds one second.
     *
     * <p>Retention erased most of the conversation before the delete. Those entries still match the join, and each batch
     * runs the same plan, so the last 20 batches prove it. One statement for all 20 also exceeds one second: a batch
     * takes a tenth of a second or more.
     */
    @Test
    void shouldEraseALongConversationInShortStatementsWhenTheStatisticsAreStale() {
        User developer = persistUser("delete-all-developer");
        Workspace workspace = createWorkspace("delete-all", "Hephaestus", "delete-all-org", AccountType.ORG, developer);
        Workspace elsewhere =
                createWorkspace("delete-all-else", "Hephaestus", "delete-all-else-org", AccountType.ORG, developer);
        long developerAccountId = accountId(developer);
        // Two conversations make this workspace the only common value when PostgreSQL samples the table.
        conversations.findOrCreateMain(workspace.getId(), developerAccountId);
        User colleague = persistUser("delete-all-colleague");
        ensureMembership(workspace, colleague, Membership.WorkspaceRole.MEMBER);
        conversations.findOrCreateMain(workspace.getId(), accountId(colleague));
        schemaOwner.execute("ALTER TABLE conversation SET (autovacuum_enabled = false)");
        try {
            schemaOwner.execute("ANALYZE conversation");
            Conversation longConversation = conversations.findOrCreateMain(elsewhere.getId(), developerAccountId);
            eraseWithStaleConversationStatistics(elsewhere, longConversation);
            assertThat(jdbcTemplate.queryForObject(
                            "SELECT count(*) FROM conversation_entry WHERE conversation_id = ? AND redacted_at IS NULL",
                            Long.class,
                            longConversation.getId()))
                    .isZero();
            // Other tests read across the whole ledger.
            deleteFiller(longConversation);
        } finally {
            schemaOwner.execute("ALTER TABLE conversation RESET (autovacuum_enabled)");
            schemaOwner.execute("ANALYZE conversation, conversation_entry");
        }
    }

    /** Nothing refers to the filler entries, so no trigger has to look for such a row once for each of them. */
    private void deleteFiller(Conversation conversation) {
        filler("DELETE FROM conversation_entry WHERE conversation_id = ?", conversation.getId());
    }

    /** The filler names rows that exist, so a write of it needs no check of its foreign keys for each entry. */
    private void filler(String sql, Object... values) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbcTemplate.execute("SET LOCAL session_replication_role = replica");
            jdbcTemplate.update(sql, values);
        });
    }

    private void eraseWithStaleConversationStatistics(Workspace elsewhere, Conversation longConversation) {
        Conversation erased =
                conversations.findOrCreateMain(elsewhere.getId(), accountId(persistUser("delete-all-erased-owner")));
        filler("""
                INSERT INTO conversation_entry (id, workspace_id, conversation_id, account_id, seq, kind, surface, text,
                                                created_at, redacted_at)
                SELECT gen_random_uuid(), ?, ?, ?, s, CASE WHEN s % 3 = 0 THEN 'TOOL_RESULT' ELSE 'USER' END, 'APP', '',
                       now(), now()
                FROM generate_series(1, 5000) s
                """, elsewhere.getId(), erased.getId(), erased.getAccountId());
        schemaOwner.execute("ALTER TABLE conversation_entry SET (autovacuum_enabled = false)");
        try {
            schemaOwner.execute("ANALYZE conversation_entry");
            deleteFiller(erased);
            int count = 66_000;
            int erasedByRetention = count - 20 * ConversationRedaction.REDACTION_BATCH;
            filler(
                    """
                    INSERT INTO conversation_entry (id, workspace_id, conversation_id, account_id, seq, kind, surface,
                                                    text, created_at, redacted_at)
                    SELECT gen_random_uuid(), ?, ?, ?, s, 'ANSWER', 'APP', CASE WHEN s <= ? THEN '' ELSE 'filler' END,
                           now(), CASE WHEN s <= ? THEN now() END
                    FROM generate_series(1, ?) s
                    """,
                    elsewhere.getId(),
                    longConversation.getId(),
                    longConversation.getAccountId(),
                    erasedByRetention,
                    erasedByRetention,
                    count);

            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                jdbcTemplate.execute("SET LOCAL plan_cache_mode = force_custom_plan");
                jdbcTemplate.execute("SET LOCAL statement_timeout = '1s'");
                deletions.delete(elsewhere.getId(), longConversation.getAccountId());
            });
        } finally {
            schemaOwner.execute("ALTER TABLE conversation_entry RESET (autovacuum_enabled)");
        }
    }
}
