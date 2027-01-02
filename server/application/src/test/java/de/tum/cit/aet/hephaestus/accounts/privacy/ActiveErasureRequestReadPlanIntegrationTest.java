package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequestRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Requests never leave the table, so the reads that look only for active erasures must not scan every receipt. */
class ActiveErasureRequestReadPlanIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private PersonDataRequestRepository requests;

    @Autowired
    private Removals removals;

    @Autowired
    private SqlReadMeasurement reads;

    @Autowired
    private QueryPlans plans;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ObjectMapper mapper;

    /**
     * Each store that a removal selects rows from holds them as its own kind only, until the removal completes: a result
     * (#5223), a result whose text it clears, feedback (#5622) and a trial.
     */
    @ParameterizedTest
    @CsvSource({"review_check, id, CHECK", "feedback, id, FEEDBACK", "trial, id, TRIAL"})
    void shouldHoldASelectedRowAsItsKindOnlyWhileItsErasureIsActive(String store, String column, Removals.Held kind) {
        for (var state : PersonDataRequest.State.values()) {
            UUID row = UUID.randomUUID();
            request(
                    state,
                    mapper.writeValueAsString(Map.of(
                            store,
                            new PersonDataSelection(List.of(new PersonDataSelection.RowKey(
                                    Map.of(column, row.toString(), "workspace_id", "1")))))));
            boolean active = state == PersonDataRequest.State.ERASING || state == PersonDataRequest.State.FAILED;
            var asked = List.of(row, UUID.randomUUID());

            for (var other : Removals.Held.values()) {
                Set<UUID> held = active && other == kind ? Set.of(row) : Set.of();
                assertThat(removals.held(other, asked))
                        .as("%s of %s", other, state)
                        .isEqualTo(held);
                assertThat(new TransactionTemplate(transactionManager)
                                .<Set<UUID>>execute(status -> removals.heldInSnapshot(other, asked)))
                        .as("%s of %s in the caller's transaction", other, state)
                        .isEqualTo(held);
            }
        }
        assertThat(removals.held(kind, List.of())).isEmpty();
    }

    /** A removal that completes after the caller's snapshot: the snapshot still has what the removal deleted. */
    @Test
    void shouldStillHoldInTheCallersSnapshotWhatACompletedRemovalNoLongerHolds() {
        UUID result = UUID.randomUUID();
        UUID removal = request(
                PersonDataRequest.State.ERASING,
                "{\"review_check\":{\"rows\":[{\"columns\":{\"id\":\"" + result + "\"}}]}}");
        var snapshot = new TransactionTemplate(transactionManager);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        var meanwhile = new TransactionTemplate(transactionManager);
        meanwhile.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        snapshot.executeWithoutResult(status -> {
            jdbc.queryForObject("SELECT state FROM person_data_request WHERE id=?", String.class, removal);
            meanwhile.executeWithoutResult(
                    ignored -> requests.findById(removal).orElseThrow().complete(Instant.now()));

            assertThat(removals.heldInSnapshot(Removals.Held.CHECK, List.of(result)))
                    .containsExactly(result);
            assertThat(removals.held(Removals.Held.CHECK, List.of(result))).isEmpty();
        });
    }

    @Test
    void shouldAnswerFromTheCallersSnapshotOnlyInATransaction() {
        assertThatThrownBy(() -> removals.heldInSnapshot(Removals.Held.CHECK, List.of(UUID.randomUUID())))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void shouldReadActiveErasuresThroughAnIndexWhenTheTableHoldsReceipts() {
        request(PersonDataRequest.State.COMPLETE, UUID.randomUUID());

        var interrupted = reads.measure(() -> requests.findInterruptedForPerson(1L, "[]"));
        var suppressedResults =
                reads.measure(() -> removals.held(Removals.Held.CHECK, List.of(UUID.randomUUID(), UUID.randomUUID())));

        assertThat(plans.fullScans(interrupted.sql())).isEmpty();
        assertThat(plans.fullScans(suppressedResults.sql())).isEmpty();
    }

    /** Reaches each state the way the service does; only the preview expiry is SQL. */
    private void request(PersonDataRequest.State state, UUID result) {
        request(state, "{\"review_check\":{\"rows\":[{\"columns\":{\"id\":\"" + result + "\"}}]}}");
    }

    private UUID request(PersonDataRequest.State state, String selections) {
        var request = new StoredPersonDataRequest();
        request.setSelectionsJson(selections);
        switch (state) {
            case PREVIEW, EXPIRED -> {}
            case ERASING -> request.startErasure(null);
            case FAILED -> {
                request.startErasure(null);
                request.fail("TEST");
            }
            case COMPLETE -> {
                request.startErasure(null);
                request.complete(Instant.now());
            }
        }
        requests.saveAndFlush(request);
        if (state == PersonDataRequest.State.EXPIRED)
            jdbc.update(
                    "UPDATE person_data_request SET state='EXPIRED',scope_json=NULL,selections_json=NULL WHERE id=?",
                    request.getId());
        return Objects.requireNonNull(request.getId());
    }
}
