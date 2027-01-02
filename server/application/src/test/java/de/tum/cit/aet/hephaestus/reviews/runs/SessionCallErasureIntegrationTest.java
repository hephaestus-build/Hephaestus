package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.ai.budgets.runtime.RuntimePayments;
import de.tum.cit.aet.hephaestus.ai.models.runtime.SessionCallbacks.Binding;
import de.tum.cit.aet.hephaestus.ai.usage.UsageDataCatalog;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** The calls that a person's sessions made are in the person's export, and the erasure takes the person off them. */
class SessionCallErasureIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String CALL = "a".repeat(64);
    private static final String INPUT = "b".repeat(64);

    @Autowired
    private UsageDataCatalog catalog;

    @Autowired
    private List<AccountAbsorptionContributor> absorptions;

    @Autowired
    private RuntimePayments payments;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private JsonMapper json;

    private long workspace;
    private long person;
    private long colleague;

    @BeforeEach
    void seed() {
        String name = "session-calls-" + UUID.randomUUID().toString().substring(0, 8);
        var owner = persistUser(name);
        workspace = Objects.requireNonNull(createWorkspace(name, "Session calls", name, AccountType.ORG, owner)
                .getId());
        person = accountId(owner);
        colleague = accountId(persistUser(name + "-2"));
    }

    @Test
    void shouldExportAndDetachTheCallsOfThePersonsSessionsOnly() {
        UUID personal = open(personalSessionOf(person));
        UUID calibration = open(new Binding(workspace, "calibration:" + UUID.randomUUID(), person, 1, "OPERATIONAL"));
        UUID other = open(personalSessionOf(colleague));
        UUID work = open(new Binding(workspace, "session:shared:5", 0, 1, "OPERATIONAL"));
        var untouched = List.of(row(other), row(work));
        var store = ledger();
        var scope = new PersonScope(person, List.of(), List.of());

        var selection = store.select(scope);
        assertThat(selection.rows()).hasSize(1);
        var exported = PersonDataBundles.records(store, selection, scope);
        assertThat(exported)
                .singleElement()
                .satisfies(entry -> assertThat(entry.path("session_calls")
                                .valueStream()
                                .map(call -> call.path("id").asString()))
                        .containsExactlyInAnyOrder(personal.toString(), calibration.toString()));
        // A call that opens after the selection belongs to the same sessions.
        UUID late = open(personalSessionOf(person), "c".repeat(64));
        assertThat(in(() -> store.erase(selection, scope))).isEqualTo(1);

        for (UUID call : List.of(personal, calibration, late)) {
            assertThat(row(call))
                    .containsEntry("session_account_id", null)
                    .containsEntry("call_state", "SETTLED")
                    .hasEntrySatisfying(
                            "cost_bound_usd",
                            bound -> assertThat((BigDecimal) bound).isEqualByComparingTo("0.50"));
            assertThat(cause(call)).as("what started the turn").isNull();
        }
        assertThat(row(personal).get("source_id"))
                .as("the digest of the account no longer finds the call")
                .isNotEqualTo(attempt(personalSessionOf(person), CALL).run());
        assertThat(List.of(row(other), row(work))).isEqualTo(untouched);
        assertThat(store.select(scope).rows()).isEmpty();
    }

    /** The bill of a call has no check of its person, so it can come at any time after the erasure began. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldCountTheBillOfACallThatMeetsTheErasureOfItsPerson(boolean billFirst) {
        UUID call = open(personalSessionOf(person));
        var scope = new PersonScope(person, List.of(), List.of());
        var store = ledger();
        Tx<Boolean> bill =
                billFirst ? Tx.stopping(() -> bill(call), "for no key update") : Tx.running(() -> bill(call));
        Tx<Long> erasure = billFirst
                ? Tx.running(() -> erase(store, scope))
                : Tx.stopping(() -> erase(store, scope), "WITH held AS MATERIALIZED");

        var waited = billFirst
                ? meetings.meet(bill, erasure).secondWaited()
                : meetings.meet(erasure, bill).secondWaited();

        assertThat(waited).isTrue();
        assertThat(row(call))
                .containsEntry("session_account_id", null)
                .containsEntry("call_state", "ENDED")
                .containsEntry("input_tokens", 40L)
                .containsEntry("output_tokens", 5L)
                .hasEntrySatisfying(
                        "source_id",
                        source -> assertThat(source)
                                .isNotEqualTo(
                                        attempt(personalSessionOf(person), CALL).run()));
        // The runtime sends a bill again when it missed the answer.
        assertThat(bill(call)).isTrue();
    }

    @Test
    void shouldGiveTheCallsOfAnUnclaimedAccountToTheAccountThatClaimsIt() {
        UUID call = open(personalSessionOf(person));
        UUID own = open(personalSessionOf(colleague));

        in(() -> {
            absorptions.stream()
                    .filter(one -> one.getClass().getSimpleName().startsWith("SessionCallAbsorption"))
                    .forEach(one -> one.absorb(colleague, person));
            return true;
        });

        assertThat(row(call)).containsEntry("session_account_id", colleague);
        assertThat(row(own)).containsEntry("session_account_id", colleague);
    }

    private Binding personalSessionOf(long account) {
        return new Binding(workspace, "session:personal:" + workspace + "/" + account, account, 1, "PERSONAL");
    }

    private RuntimePayments.Attempt attempt(Binding binding, String call) {
        return SessionOperations.attempt(
                binding,
                json.createObjectNode().put("call", call).put("attempt", 1).put("inputDigest", INPUT));
    }

    private UUID open(Binding binding) {
        return open(binding, CALL);
    }

    /** A call that is at its provider, under the id and the person that a reservation gives it. */
    private UUID open(Binding binding, String call) {
        var attempt = attempt(binding, call);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO llm_usage_event(id, workspace_id, job_type, source_type, source_id, source_attempt, model_kind,
                    runtime_call, runtime_attempt, session_account_id, call_state, initial_pricing_state, pricing_state,
                    applied_per_1m_input_usd, applied_per_1m_output_usd, cost_usd, cost_bound_usd, dispatched_at,
                    runtime_expires_at, occurred_at, started_at)
                VALUES (?, ?, 'RUNTIME_SESSION', 'CONVERSATION_TURN', ?, 1, 'CHAT', ?, CAST(? AS jsonb), ?, 'OPEN', 'PRICED',
                    'PRICED', 1, 1, 0, 0.50, now(), now() + interval '1 minute', now(), now())
                """, id, workspace, attempt.run(), call, """
                {"role":"personal","maxInput":100,"maxOutput":10,"inputDigest":"%s","cause":{"source":"person","root":"asked"}}
                """.formatted(INPUT), attempt.sessionAccount());
        return id;
    }

    private boolean bill(UUID call) {
        var body = json.createObjectNode().put("lease", call.toString()).put("end", "usable");
        body.putObject("usage")
                .put("input", 40)
                .put("output", 5)
                .put("cached", 0)
                .put("elapsedMs", 10);
        body.putObject("response").put("id", CALL).put("digest", INPUT);
        return Objects.requireNonNull(fixtureSql
                .transactionsOf(workspace)
                .execute(status -> payments.settle(attempt(personalSessionOf(person), CALL), body, "bill")
                        .path("recorded")
                        .asBoolean(false)));
    }

    private long erase(PersonDataContributor store, PersonScope scope) {
        return in(() -> store.erase(store.select(scope), scope));
    }

    private <T> T in(Supplier<T> work) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> work.get()));
    }

    private PersonDataContributor ledger() {
        return personDataSteps.of(catalog.contributors().stream()
                .filter(store -> store.store().equals("llm_usage_event"))
                .findFirst()
                .orElseThrow());
    }

    private Map<String, @Nullable Object> row(UUID call) {
        return jdbc.queryForMap("""
                SELECT source_id, session_account_id, call_state, input_tokens, output_tokens, cost_bound_usd
                FROM llm_usage_event WHERE id = ?
                """, call);
    }

    private @Nullable String cause(UUID call) {
        return jdbc.queryForObject(
                "SELECT runtime_attempt->>'cause' FROM llm_usage_event WHERE id = ?", String.class, call);
    }
}
