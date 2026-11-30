package de.tum.cit.aet.hephaestus.conversation;

import static org.assertj.core.api.Assertions.fail;

import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspace.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.AccountType;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import java.util.ArrayList;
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
 * PROBE, never merged: does a cached generic plan make a 70,002-entry redaction take minutes (merge group runs
 * 46326686544 and 46406147414)? Each mode runs on one connection in a rolled-back transaction: six one-entry redactions
 * make PgJDBC prepare the statements on the server, then the large redaction runs under a 60 s statement timeout.
 */
class ConversationRedactionPlanProbeIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationEntryService entries;

    @Autowired
    private ConversationEntryRepository entryRepository;

    @Autowired
    private ConversationRedaction redaction;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    @Timeout(value = 15, unit = TimeUnit.MINUTES)
    void probeThePlanOfALargeRedaction() {
        User developer = persistUser("plan-probe-developer");
        Workspace workspace = createWorkspace("plan-probe", "Hephaestus", "plan-org", AccountType.ORG, developer);
        Conversation main = conversations.findOrCreateMain(workspace.getId(), accountId(developer));
        List<UUID> warmUp = new ArrayList<>();
        for (int i = 0; i < 6; i++)
            warmUp.add(entries.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("w" + i))
                    .getId());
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
        List<UUID> named = jdbcTemplate.query(
                "SELECT id FROM conversation_entry WHERE conversation_id = ? AND text = 'secret'",
                (row, index) -> Objects.requireNonNull(row.getObject(1, UUID.class)),
                main.getId());
        var report = new StringBuilder("ids=" + named.size());
        for (String mode : List.of("force_custom_plan", "force_generic_plan", "auto")) {
            report.append("; ").append(mode).append('=').append(run(mode, warmUp, named));
        }
        fail("PROBE " + report);
    }

    private String run(String mode, List<UUID> warmUp, List<UUID> named) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            status.setRollbackOnly();
            jdbcTemplate.execute("SET LOCAL plan_cache_mode = " + mode);
            jdbcTemplate.execute("SET LOCAL statement_timeout = '60s'");
            String backend = String.valueOf(jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Integer.class));
            for (UUID id : warmUp) redaction.redact(List.of(id));
            long start = System.nanoTime();
            try {
                redaction.redact(named);
                return (System.nanoTime() - start) / 1_000_000 + "ms(pid " + backend + ")";
            } catch (RuntimeException e) {
                status.setRollbackOnly();
                return "FAILED after " + (System.nanoTime() - start) / 1_000_000 + "ms: "
                        + e.getClass().getSimpleName() + " "
                        + String.valueOf(e.getMessage()).lines().findFirst().orElse("");
            }
        }));
    }
}
