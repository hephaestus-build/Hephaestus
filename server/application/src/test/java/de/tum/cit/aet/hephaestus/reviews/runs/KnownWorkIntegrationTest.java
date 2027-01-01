package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.evidence.EvidenceWriters;
import de.tum.cit.aet.hephaestus.context.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.evidence.pin.adapter.ArtifactErasure;
import de.tum.cit.aet.hephaestus.learning.version.RuntimePackages;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.reviews.review.AbstractCheckAdmissionIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData.Pending;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What a run learns from an earlier review, against the erasure of a person whose words are in it. */
class KnownWorkIntegrationTest extends AbstractCheckAdmissionIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private KnownWork known;

    @Autowired
    private RunSections sections;

    @Autowired
    private RunQuestions questions;

    @Autowired
    private EvidenceWriters writers;

    @Autowired
    private ReviewAssignmentQuery assignments;

    @Autowired
    private ReviewRunRepository runs;

    @Autowired
    private ReviewRequestTransactions transactions;

    @Autowired
    private ArtifactErasure copies;

    @Autowired
    private TransactionTemplate tx;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private JsonMapper json;

    private Scenario scenario;
    private long workspace;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        workspace = Objects.requireNonNull(scenario.workspace().getId());
    }

    /** The comment is gone from the work, so the copy of the second review does not name its writer. */
    @Test
    void shouldEndARunThatGotTheWordsOfAnErasedPersonFromAnEarlierReview() {
        var writer = new PersonIdentity(4, "42", null);
        var first = data.check(scenario, CheckOutcome.NOT_MET, Instant.now().minusSeconds(60));
        assertThat(jdbc.update("""
                INSERT INTO evidence SELECT (jsonb_populate_record(NULL::evidence, to_jsonb(e) || jsonb_build_object(
                    'id',gen_random_uuid(),'ordinal',e.ordinal+1,'quote','Words of the writer',
                    'writer_keys',jsonb_build_array(?::text)))).*
                FROM evidence e WHERE e.check_id=? ORDER BY e.ordinal DESC LIMIT 1
                """, SourceDependencies.writer(writer), first.getId()))
                .isOne();
        var told = running(scenario);
        var other = running(data.onOtherWork(scenario));

        assertThat(started(told).findValuesAsString("quote")).contains("Words of the writer");
        assertThat(started(other).findValuesAsString("quote")).isEmpty();
        erase(writer);

        assertThat(state(told)).isEqualTo(List.of("CANCELLED", "deleted", 0));
        assertThat(state(other)).isEqualTo(List.of("RUNNING", "ready", 1));
    }

    /** A review whose run has a copy of its work and one recorded step. */
    private Pending running(Scenario of) {
        var pending = admissions.about(of, of.account().getId(), ReviewAudience.PERSONAL);
        admissions.running(pending);
        var owner = PostgreSQLTestContainer.ownerJdbc();
        var review = pending.review().getId();
        owner.update("""
                INSERT INTO artifact(organization_id,workspace_id,id,review_id,request_key,state,created_at,expires_at,
                    object_version,object_key,metadata)
                SELECT organization_id,id,?,?,?,'ready',now(),now()+interval '1 day','1',decode(repeat('00',65),'hex'),'{}'
                FROM workspace WHERE id=?
                """, review, review, review.toString(), workspace);
        owner.update(
                "INSERT INTO artifact_dependency(workspace_id,artifact_id,ordinal,source_key) VALUES (?,?,1,?)",
                workspace,
                review,
                SourceDependencies.item(workspace, pending.review().getItemId()));
        owner.update(
                "UPDATE review SET runtime_pin=?::jsonb,runtime_manifest_id=? WHERE id=?",
                pin(review).toString(),
                review,
                review);
        owner.update("""
                INSERT INTO run_event(workspace_id,run_id,position,digest,event)
                VALUES (?,?,1,repeat('a',64),'{"kind":"progress"}')
                """, workspace, run(review));
        return pending;
    }

    /** What the runtime gets to start the run of the review. */
    private JsonNode started(Pending pending) {
        var review = pending.review();
        var practice = pending.scenario().practice();
        long practiceId = Objects.requireNonNull(practice.getId());
        var packages = mock(RuntimePackages.class);
        var published = new RuntimePackages.Published(
                1, "default", json.readTree("{\"source\":\"\",\"roles\":{},\"dependencies\":[]}"));
        when(packages.published(anyLong(), anyLong())).thenReturn(Optional.of(published));
        var bodies = new RuntimeStartBody(packages, sections, known, questions, writers, json);
        return transactions.writeOfWorkspace(workspace, () -> {
            var stored = runs.findByWorkspaceIdAndRunId(workspace, run(review.getId()))
                    .orElseThrow();
            var run = new ReviewRun(
                    workspace,
                    review.getId(),
                    published.version(),
                    stored.getDependencies(),
                    stored.getEarlierRunId(),
                    Instant.EPOCH);
            var target = new ReviewTarget(
                    run,
                    practiceId,
                    Objects.requireNonNull(practice.getCurrentVersion().getId()),
                    review.getItemId(),
                    pending.developerId(),
                    "AUTHOR");
            var held = new RunAuthority.Locked(
                    review,
                    run,
                    List.of(target),
                    assignments.findForItem(workspace, review.getId(), review.getItemId(), List.of(practiceId)),
                    Set.of(),
                    _ -> false);
            return bodies.of(held, pin(review.getId()));
        });
    }

    private JsonNode pin(UUID copy) {
        var pin = json.createObjectNode();
        pin.putObject("manifest").put("id", copy.toString());
        return pin;
    }

    private void erase(PersonIdentity person) {
        var scope = new PersonScope(null, List.of(person), List.of());
        var store = (PersonDataCatalog.Store) copies.contributors().getFirst();
        tx.executeWithoutResult(status -> store.erase(store.select(scope), scope));
    }

    private static UUID run(UUID review) {
        return Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject("SELECT run_id FROM review_assignment WHERE review_id=?", UUID.class, review));
    }

    /** The state of the review and of its copy, and the number of its recorded steps. */
    private static List<Object> state(Pending pending) {
        return Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        """
                        SELECT v.status,c.state,(SELECT count(*) FROM run_event e
                          JOIN review_assignment a USING (workspace_id,run_id) WHERE a.review_id=v.id)
                        FROM review v JOIN artifact c ON (c.workspace_id,c.id)=(v.workspace_id,v.id) WHERE v.id=?
                        """,
                        (row, number) -> List.of(row.getString(1), row.getString(2), row.getInt(3)),
                        pending.review().getId()));
    }
}
