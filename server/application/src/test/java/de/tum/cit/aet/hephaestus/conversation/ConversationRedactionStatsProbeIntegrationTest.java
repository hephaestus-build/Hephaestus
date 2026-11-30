package de.tum.cit.aet.hephaestus.conversation;

import static org.assertj.core.api.Assertions.fail;

import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.workspace.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.AccountType;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * PROBE, never merged: does a 70,002-entry redaction stall when the planner's statistics say that almost every entry
 * is redacted (merge group runs 46406147414 and 46451672912, 444 s each)? Autovacuum is off for the table, so only the
 * probe's own ANALYZE changes the statistics. Each case commits, as the real test does, under a 150 s statement
 * timeout.
 */
class ConversationRedactionStatsProbeIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationEntryRepository entryRepository;

    @Autowired
    private ConversationRedaction redaction;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    @Test
    @Timeout(value = 20, unit = TimeUnit.MINUTES)
    void probeTheStatisticsOfALargeRedaction() {
        var report = new StringBuilder();
        owner.execute("ALTER TABLE conversation_entry SET (autovacuum_enabled = false)");
        try {
            report.append("stale: ").append(run("stale", false));
            report.append("; fresh: ").append(run("fresh", true));
        } finally {
            owner.execute("ALTER TABLE conversation_entry RESET (autovacuum_enabled)");
        }
        fail("PROBE " + report);
    }

    private String run(String name, boolean analyzeAfterInsert) {
        User developer = persistUser("stats-probe-" + name);
        Workspace workspace =
                createWorkspace("stats-" + name, "Hephaestus", "stats-" + name, AccountType.ORG, developer);
        Conversation main = conversations.findOrCreateMain(workspace.getId(), accountId(developer));
        Conversation other =
                conversations.findOrCreateMain(workspace.getId(), accountId(persistUser("stats-probe-other-" + name)));
        // Statistics that say almost every entry is redacted, as after a test class that erases most of its entries.
        jdbcTemplate.update("""
                INSERT INTO conversation_entry (id, workspace_id, conversation_id, account_id, seq, kind, surface, text,
                                                created_at, redacted_at)
                SELECT gen_random_uuid(), ?, ?, ?, s, 'ANSWER', 'APP', '', now(), now()
                FROM generate_series(1, 5000) s
                """, workspace.getId(), other.getId(), other.getAccountId());
        owner.execute("ANALYZE conversation_entry");
        String before = nullFraction();
        long first = entryRepository.findMaxSeqByWorkspaceIdAndConversationId(workspace.getId(), main.getId()) + 1;
        jdbcTemplate.update(
                """
                INSERT INTO conversation_entry (id, workspace_id, conversation_id, account_id, seq, kind, surface, text,
                                          payload, created_at)
                SELECT gen_random_uuid(), ?, ?, ?, s, CASE WHEN s < ? THEN 'ANSWER' ELSE 'TOOL_RESULT' END, 'APP',
                       'secret',
                       jsonb_build_object('type', 'message', 'id', 'pi-' || s, 'message',
                           jsonb_build_object('role', 'toolResult', 'toolName', 'fetch_context', 'toolCallId', 'c' || s,
                               'content', jsonb_build_array(jsonb_build_object('type', 'text', 'text', 'secret')))),
                       now()
                FROM generate_series(?, ?) s
                """, workspace.getId(), main.getId(), main.getAccountId(), first + 150, first, first + 70_000);
        if (analyzeAfterInsert) owner.execute("ANALYZE conversation_entry");
        String after = nullFraction();
        List<UUID> named = jdbcTemplate.query(
                "SELECT id FROM conversation_entry WHERE conversation_id = ? AND text = 'secret'",
                (row, index) -> Objects.requireNonNull(row.getObject(1, UUID.class)),
                main.getId());
        long start = System.nanoTime();
        String outcome = Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            jdbcTemplate.execute("SET LOCAL statement_timeout = '150s'");
            try {
                redaction.redact(named);
                return "ok";
            } catch (RuntimeException e) {
                status.setRollbackOnly();
                return "FAILED " + e.getClass().getSimpleName();
            }
        }));
        return "ids=" + named.size() + " redacted_at null_frac before insert=" + before + " at redact=" + after + " "
                + outcome + " after " + (System.nanoTime() - start) / 1_000_000 + " ms";
    }

    private String nullFraction() {
        return String.valueOf(owner.queryForList(
                "SELECT null_frac FROM pg_stats WHERE tablename = 'conversation_entry' AND attname = 'redacted_at'"));
    }
}
