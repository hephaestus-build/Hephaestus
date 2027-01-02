package de.tum.cit.aet.hephaestus.ai.budgets.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.ai.models.LlmAuthMode;
import de.tum.cit.aet.hephaestus.ai.models.LlmCallPool;
import de.tum.cit.aet.hephaestus.ai.models.LlmCallPoolRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelPrice;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelRepository;
import de.tum.cit.aet.hephaestus.ai.models.PricingMode;
import de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource;
import de.tum.cit.aet.hephaestus.ai.models.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.ai.models.config.WorkspaceModelAssignment;
import de.tum.cit.aet.hephaestus.ai.models.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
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

    @Autowired
    private OwnerScope owners;

    @Autowired
    private LlmConnectionRepository connections;

    @Autowired
    private LlmModelRepository models;

    @Autowired
    private LlmModelPriceRepository prices;

    @Autowired
    private WorkspaceModelAssignmentRepository assignments;

    @Autowired
    private SystemSecrets secrets;

    @Test
    void shouldGiveTheKeyOnceForAReservedCallAndStoreItNowhere() {
        String key = "planted-key-" + UUID.randomUUID();
        long workspace = createWorkspace(
                        "reserved-call", "Reserved", "reserved-org", AccountType.ORG, persistUser("reserved-owner"))
                .getId();
        var route = new ModelRoute(
                workspace,
                assignedModel(workspace, key),
                UsageFundingSource.INSTANCE,
                DataHandlingTier.UNDECLARED,
                ModelTarget.NONE);
        var attempt = new RuntimePayments.Attempt(workspace, null, UUID.randomUUID(), "call", 1, "digest");
        var question = new RuntimePayments.Question("1", "judge", 50, 0, true, false, null);

        var grant = write(workspace, () -> payments.reserve(attempt, route, question));
        assertThat(grant.path("state").asString()).isEqualTo("granted");
        String lease = grant.required("lease").asString();

        // The check of the address runs with no transaction, as in production.
        String permitted = permittedAddress(attempt);
        assertThat(permitted).isEqualTo(LlmCatalogTestFixtures.PUBLIC_BASE_URL);
        assertThat(write(workspace, () -> payments.dispatch(attempt, route, lease, permitted)))
                .isEqualTo(new ModelPermission(
                        "send",
                        LlmCatalogTestFixtures.PUBLIC_BASE_URL + "/chat/completions",
                        "judge",
                        new ModelPermission.Key("authorization", key)));

        assertThat(permittedAddress(attempt)).isNull();
        assertThat(write(workspace, () -> payments.dispatch(attempt, route, lease, null)))
                .isEqualTo(ModelPermission.RECONCILE);
        assertThat(jdbc.queryForObject(
                        "SELECT to_jsonb(e)::text FROM llm_usage_event e WHERE id = ?::uuid", String.class, lease))
                .doesNotContain(key);
    }

    private @Nullable String permittedAddress(RuntimePayments.Attempt attempt) {
        return OrganizationJobs.workspace(attempt.workspace()).call(() -> payments.permittedAddress(attempt));
    }

    private <T> T write(long workspace, Supplier<T> call) {
        return Objects.requireNonNull(transactions.execute(_ -> {
            owners.ofWorkspaceJob(workspace);
            return call.get();
        }));
    }

    /** @return the assignment of a priced model of the instance, whose provider takes {@code key} */
    private long assignedModel(long workspace, String key) {
        String slug = "reserved-" + UUID.randomUUID();
        var connection = LlmCatalogTestFixtures.connection(slug);
        connection.setBaseUrl(LlmCatalogTestFixtures.PUBLIC_BASE_URL);
        connection.setAuthMode(LlmAuthMode.BEARER);
        connection.replaceApiKey(key, secrets);
        var model = LlmCatalogTestFixtures.model(connections.save(connection), slug, "judge");
        model.setContextWindow(100_000);
        model.setMaxOutputTokens(4_000);
        model = models.save(model);
        var price = new LlmModelPrice();
        price.setModel(model);
        price.setPricingMode(PricingMode.PRICED);
        price.setPer1mInputUsd(BigDecimal.ONE);
        price.setPer1mOutputUsd(BigDecimal.ONE);
        price.setEffectiveFrom(Instant.now());
        prices.save(price);
        var assignment = new WorkspaceModelAssignment();
        assignment.setWorkspaceId(workspace);
        assignment.setPurpose(ModelPurpose.CONVERSATION);
        assignment.setInstanceModel(model);
        assignment.setDataHandlingTier(DataHandlingTier.UNDECLARED);
        assignment.setEnabled(true);
        return OrganizationJobs.workspace(workspace)
                .call(() -> assignments.saveAndFlush(assignment).getId());
    }

    @Test
    void shouldRaiseTheLimitOnceWhenAProviderAnswerIsReplayed() {
        long workspace = createWorkspace(
                        "replayed-call", "Replay", "replay-org", AccountType.ORG, persistUser("replay-owner"))
                .getId();
        UUID run = UUID.randomUUID();
        UUID lease = UUID.randomUUID();
        OrganizationJobs.workspace(workspace)
                .run(() -> transactions.executeWithoutResult(tx -> {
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
                    var receipt = json.createObjectNode()
                            .put("lease", lease.toString())
                            .put("end", "usable");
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
                }));
    }
}
