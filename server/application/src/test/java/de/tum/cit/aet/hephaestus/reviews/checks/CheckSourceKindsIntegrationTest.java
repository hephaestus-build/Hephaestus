package de.tum.cit.aet.hephaestus.reviews.checks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckAdmission;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.sql.Array;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A check records the source kinds that it rests on when it is written, once. A history read then carries those kinds
 * and loads no evidence.
 */
class CheckSourceKindsIntegrationTest extends BaseIntegrationTest {
    private static final String KIND = "scm.pull-request.diff";

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewAdmissionData admissions;

    @Autowired
    CheckAdmission admission;

    @Autowired
    CheckRepository queries;

    @Autowired
    @FixtureSql.Rows
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactions;

    @Test
    void shouldRecordTheSourceKindsOnce() throws Exception {
        var scenario = data.scenario();
        long workspaceId = scenario.workspace().getId();
        var pending =
                admissions.pending(scenario, Instant.now(), scenario.account().getId());
        var id = Objects.requireNonNull(OrganizationJobs.workspace(workspaceId)
                .call(() -> new TransactionTemplate(transactions)
                        .execute(status -> admission
                                .admit(
                                        workspaceId,
                                        pending.review(),
                                        new CheckAdmission.Closed(
                                                admissions.candidate(pending, CheckOutcome.NOT_MET),
                                                null,
                                                null,
                                                null,
                                                null,
                                                CapturedTextProbe.NONE,
                                                new PinnedEvidence.Reads(
                                                        Set.of(), Set.of(new SourceKind("work.part")))),
                                        Instant.now())
                                .check()
                                .getId())));
        var recorded = queries.findById(id).orElseThrow();
        assertThat(recorded.getItemKind()).isEqualTo(scenario.item().getKind().value());
        assertThat(kinds(workspaceId, id)).containsExactly(KIND, "work.part");

        // Recorded kinds never change.
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE review_check SET source_kinds = '{outline.document}' WHERE workspace_id=? AND id=?",
                        workspaceId,
                        id))
                .isInstanceOf(DataAccessException.class);
        assertThat(kinds(workspaceId, id)).containsExactly(KIND, "work.part");
    }

    private @Nullable List<String> kinds(long workspaceId, UUID id) {
        return jdbc.queryForObject(
                "SELECT source_kinds FROM review_check WHERE workspace_id=? AND id=?",
                (rows, n) -> {
                    Array array = rows.getArray(1);
                    return array == null ? null : Arrays.asList((String[]) array.getArray());
                },
                workspaceId,
                id);
    }
}
