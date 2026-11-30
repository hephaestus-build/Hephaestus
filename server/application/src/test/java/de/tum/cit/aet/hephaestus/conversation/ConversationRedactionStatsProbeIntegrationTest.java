package de.tum.cit.aet.hephaestus.conversation;

import static org.assertj.core.api.Assertions.fail;

import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.workspace.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.AccountType;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/**
 * PROBE, never merged: the plans of a 70,001-entry redaction when the planner's statistics say that almost every entry
 * is redacted, and after an ANALYZE (probe #5777: over 150 s against 2.3 s). Autovacuum is off for the table, so only
 * the probe's own ANALYZE changes the statistics. It explains the statements and runs none.
 */
class ConversationRedactionStatsProbeIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(ConversationRedactionStatsProbeIntegrationTest.class);

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationEntryRepository entryRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    @Test
    @Timeout(value = 20, unit = TimeUnit.MINUTES)
    void probeTheStatisticsOfALargeRedaction() {
        var report = new StringBuilder();
        owner.execute("ALTER TABLE conversation_entry SET (autovacuum_enabled = false)");
        try {
            report.append("STALE ").append(run("stale", false));
            report.append("\nFRESH ").append(run("fresh", true));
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
        var ids = named.stream().map(UUID::toString).collect(Collectors.joining(",", "{", "}"));
        var params = new MapSqlParameterSource()
                .addValue("ids", ids)
                .addValue("erased", "erased")
                .addValue("withTargets", true)
                .addValue("withCopiedAnswers", false)
                .addValue("withDerivedAnswers", false);
        var plans = new StringBuilder();
        for (String method : List.of("lockTreesOf", "redactWithCopies")) {
            String sql = Arrays.stream(ConversationEntryRepository.class.getMethods())
                    .filter(m -> m.getName().equals(method))
                    .map(m ->
                            Objects.requireNonNull(m.getAnnotation(Query.class)).value())
                    .findFirst()
                    .orElseThrow();
            var plan =
                    new NamedParameterJdbcTemplate(jdbcTemplate).queryForList("EXPLAIN " + sql, params, String.class);
            log.warn(
                    "PLAN {} {} (redacted_at null_frac {} then {}):\n{}",
                    name,
                    method,
                    before,
                    after,
                    String.join("\n", plan));
            plans.append("\n")
                    .append(method)
                    .append(":\n")
                    .append(String.join("\n", plan.subList(0, Math.min(40, plan.size()))));
        }
        return "ids=" + named.size() + " null_frac before insert=" + before + " at plan=" + after + plans;
    }

    private String nullFraction() {
        return String.valueOf(owner.queryForList(
                "SELECT null_frac FROM pg_stats WHERE tablename = 'conversation_entry' AND attname = 'redacted_at'"));
    }
}
