package de.tum.cit.aet.hephaestus.ai.budgets.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.ai.models.LlmCallPool;
import de.tum.cit.aet.hephaestus.ai.models.LlmCallPoolRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class RuntimePaymentsIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private RuntimePayments payments;

    @Autowired
    private LlmCallPoolRepository pools;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JsonMapper json;

    @Test
    void shouldRaiseTheLimitOnceWhenAProviderAnswerIsReplayed() {
        long workspace = createWorkspace(
                        "replayed-call", "Replay", "replay-org", AccountType.ORG, persistUser("replay-owner"))
                .getId();
        UUID run = UUID.randomUUID();
        UUID lease = UUID.randomUUID();
        transactions.executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            var modelPool = new LlmCallPool();
            modelPool.setSlug("replay-" + run);
            modelPool.setDisplayName("Shared");
            modelPool.setMaxConcurrentCalls(8);
            long pool = pools.saveAndFlush(modelPool).getId();
            pools.learned(pool, 4, 0);
            jdbc.update("""
                    INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,source_attempt,
                        model_kind,call_state,cost_bound_usd,started_at,occurred_at,runtime_pool_id,
                        runtime_expires_at,runtime_call,dispatched_at,runtime_attempt)
                    VALUES(?,?,'RUNTIME_SESSION','CONVERSATION_TURN',?,1,'CHAT','OPEN',0.10,
                        now(),now(),?,now()+interval '1 minute','call',now(),
                        '{"maxInput":50,"maxOutput":6,"inputDigest":"digest","saturated":true}'::jsonb)
                    """, lease, workspace, run, pool);
            var attempt = new RuntimePayments.Attempt(workspace, null, run, "call", 1, "digest");
            var receipt = json.createObjectNode().put("lease", lease.toString()).put("end", "usable");
            receipt.putObject("response").put("id", "call").put("digest", "actual");
            receipt.putObject("usage")
                    .put("input", 9)
                    .put("cached", 2)
                    .put("output", 3)
                    .put("elapsedMs", 16);
            for (int delivery = 0; delivery < 2; delivery++) {
                assertThat(payments.settle(attempt, receipt, "measured")
                                .path("recorded")
                                .asBoolean(false))
                        .isTrue();
                assertThat(pools.lockAdmission(pool).orElseThrow().getLearnedLimit())
                        .isEqualTo(5);
            }
        });
    }
}
