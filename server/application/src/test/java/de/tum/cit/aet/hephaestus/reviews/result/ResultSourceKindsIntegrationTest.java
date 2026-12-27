package de.tum.cit.aet.hephaestus.reviews.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import java.sql.Array;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A result records the source kinds that it rests on when it is written, once. A history read then carries those kinds
 * and loads no evidence. A row without recorded kinds, as an earlier release wrote it, takes them from its evidence.
 */
class ResultSourceKindsIntegrationTest extends BaseIntegrationTest {
    private static final String KIND = "scm.pull-request.diff";

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewAdmissionData admissions;

    @Autowired
    ResultClaimWriter claims;

    @Autowired
    ResultRepository queries;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactions;

    // Only the schema owner can lift the guard to stage a row that an earlier release wrote. So this test commits its
    // rows: an open test transaction would hold the lock that the owner's DDL waits
    // for.
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    @Autowired
    SqlStatementCounter statements;

    @Test
    void shouldRecordTheSourceKindsOnceAndReadAHistoryWithoutItsEvidence() throws Exception {
        var scenario = data.scenario();
        long workspaceId = scenario.workspace().getId();
        var pending =
                admissions.pending(scenario, Instant.now(), scenario.account().getId());
        var id = Objects.requireNonNull(new TransactionTemplate(transactions)
                .execute(status -> claims.write(
                                workspaceId,
                                pending.review(),
                                admissions.candidate(pending, ResultOutcome.NOT_MET),
                                Instant.now(),
                                CapturedTextProbe.NONE,
                                null)
                        .getId()));
        var recorded = queries.findById(id).orElseThrow();
        assertThat(recorded.getItemKind()).isEqualTo(scenario.item().getKind().value());
        assertThat(recorded.getItemPath()).isNull();
        assertThat(kinds(id)).containsExactly(KIND);
        var read = statements.measure(() -> history(workspaceId, pending.developerId()));
        // The light row says what the full record says.
        assertThat(read.value()).isEqualTo(queries.findById(id).orElseThrow().facts());
        assertThat(read.value().sourceKinds()).containsExactly(KIND);
        // One statement, and a row with recorded kinds reads its evidence only as a presence flag.
        assertThat(read.sql())
                .singleElement()
                .satisfies(sql -> assertThat(sql)
                        .doesNotContainPattern("(?<!THEN )\\br\\.(evidence|example)\\b(?! IS NOT NULL)"));

        // A row of an earlier release can have no kinds: a history extracts them from its evidence.
        withoutGuard("UPDATE result SET source_kinds = NULL WHERE id = ?", id);
        assertThat(history(workspaceId, pending.developerId()).sourceKinds()).containsExactly(KIND);
        // The application cannot record kinds after the insert.
        assertThatThrownBy(() -> jdbc.update("UPDATE result SET source_kinds = '{" + KIND + "}' WHERE id = ?", id))
                .hasMessageContaining("result source kinds are recorded once");

        withoutGuard("UPDATE result SET source_kinds = '{" + KIND + "}' WHERE id = ?", id);
        // Recorded kinds never change, not even for the schema owner.
        assertThatThrownBy(() -> owner.update("UPDATE result SET source_kinds = '{docs.document}' WHERE id = ?", id))
                .hasMessageContaining("result source kinds are recorded once");

        // Without recorded kinds and with a citation that names no kind, a history withholds the result.
        withoutGuard(
                "UPDATE result SET source_kinds = NULL, evidence = evidence #- '{citations,0,sourceKind}'"
                        + " WHERE id = ?",
                id);
        assertThat(history(workspaceId, pending.developerId()).sourceKinds()).isNull();
    }

    private ResultFacts history(long workspaceId, @Nullable Long developerId) {
        Objects.requireNonNull(developerId);
        var rows = queries.forDevelopersSince(workspaceId, List.of(developerId), Instant.EPOCH, false, false);
        assertThat(rows).hasSize(1);
        return rows.getFirst();
    }

    private @Nullable List<String> kinds(UUID id) {
        return jdbc.queryForObject(
                "SELECT source_kinds FROM result WHERE id = ?",
                (rows, n) -> {
                    Array array = rows.getArray(1);
                    return array == null ? null : Arrays.asList((String[]) array.getArray());
                },
                id);
    }

    // One owner transaction: no other test sees the guard lifted.
    private void withoutGuard(String update, UUID id) {
        new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(owner.getDataSource())))
                .executeWithoutResult(status -> {
                    owner.execute("ALTER TABLE result DISABLE TRIGGER result_facts");
                    owner.update(update, id);
                    // The deferred result checks must run before the guard comes back: DDL refuses pending events.
                    owner.execute("SET CONSTRAINTS ALL IMMEDIATE");
                    owner.execute("ALTER TABLE result ENABLE TRIGGER result_facts");
                });
    }
}
