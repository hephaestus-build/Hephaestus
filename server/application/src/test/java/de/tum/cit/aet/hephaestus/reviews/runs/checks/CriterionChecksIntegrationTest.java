package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.entry;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Spot;
import de.tum.cit.aet.hephaestus.learning.version.PublishedCriteria;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.reviews.checks.AnswerText;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionChecks;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionChecks.Correction;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Answer;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Claim;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Coverage;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Gap;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Left;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Output;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Place;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Proof;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Requirement;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.DisputeDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.RecordedCheckDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.WorkEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSummaries;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSummaries.Scope;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSummaries.Status;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSummaries.Summary;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Conclusion;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Course;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Disagreement;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Problem;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Question;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Written;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.privacy.adapter.ReviewPeoplePersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

@OwnerScope.StoredOwnerOperation
class CriterionChecksIntegrationTest extends BaseIntegrationTest {
    private static final Place FIRST = new Place("comment", "1");
    private static final Place SECOND = new Place("comment", "2");
    private static final String CRITERIA = """
        {"name":"Review comments","reads":[{"partType":"comment","required":true}],"criteria":[
          {"key":"comment-clarity","question":"Does the comment say what to change?",
           "expectation":"A comment says what to change.","instructions":"Judge the comment.",
           "subject":"comment","responsible":{"scope":"SUBJECT","role":"author"},
           "basis":[{"kind":"PRACTICE","practice":"the-practice"}],"learning":["the-practice"],"form":"RUBRIC","options":[
             {"key":"unclear","label":"Unclear","description":"It does not.","interpretation":"NOT_MET"},
             {"key":"clear","label":"Clear","description":"It does.","interpretation":"MET"}]}]}
        """;

    @Autowired
    private CriterionChecks checks;

    @Autowired
    private PublishedCriteria published;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ItemIndexService items;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private final Instant start = Instant.now().minus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MILLIS);
    private Scenario scenario;
    private long workspace;
    private long account;
    private PublishedCriteria.Published workflow;
    private long ada;
    private long ben;
    private final Map<Place, String> text = new HashMap<>();

    @BeforeEach
    void publish() {
        enter(data.scenario());
        text.put(FIRST, "Fix this.");
        text.put(SECOND, "Return early.");
    }

    /** Publishes the Workflow in this workspace. What follows happens there. */
    private void enter(Scenario next) {
        scenario = next;
        workspace = scenario.workspace().getId();
        account = Objects.requireNonNull(scenario.account().getId());
        workflow = published.publish(
                workspace,
                "review-comments",
                1,
                CRITERIA.replace("the-practice", scenario.practice().getSlug()));
        ada = person("ada");
        ben = person("ben");
    }

    /** How many rows each table of Reviews has for a workspace, past the row rule. */
    private static Map<String, Long> rowsOf(long workspace) {
        var all = PostgreSQLTestContainer.ownerJdbc();
        var rows = new TreeMap<String, Long>();
        for (var table : all.queryForList("""
                SELECT c.table_name FROM information_schema.columns c
                JOIN pg_tables t ON t.schemaname=c.table_schema AND t.tablename=c.table_name
                WHERE c.table_schema='reviews' AND c.column_name='workspace_id'
                """, String.class))
            rows.put(
                    table,
                    all.queryForObject(
                            "SELECT count(*) FROM reviews." + table + " WHERE workspace_id=?", Long.class, workspace));
        return rows;
    }

    private long person(String name) {
        return transaction(() -> Objects.requireNonNull(jdbc.queryForObject(
                """
                INSERT INTO provider_user(server_id,provider_user_key,name) SELECT server_id,?,? FROM item WHERE id=?
                RETURNING id
                """,
                Long.class,
                UUID.randomUUID().toString(),
                name,
                scenario.item().getId())));
    }

    private <T> T transaction(Supplier<T> work) {
        return Objects.requireNonNull(transactions.execute(_ -> {
            owners.ofWorkspaceJob(workspace);
            return work.get();
        }));
    }

    private Review review(int hour) {
        return data.activeReview(scenario, account, ReviewStatus.RUNNING, start.plus(hour, ChronoUnit.HOURS), null);
    }

    private Proof quote(Place place, long writer) {
        return new Proof(
                "LOCATION",
                false,
                scenario.item().getId(),
                "v1",
                place.partType(),
                place.partKey(),
                null,
                1,
                1,
                text.get(place),
                "On line 4: ",
                null,
                digest(place),
                null,
                null,
                null,
                List.of(writer));
    }

    private String digest(Place place) {
        return CanonicalDigest.sha256Hex(Objects.requireNonNull(text.get(place)));
    }

    /** One answer about the first comment by these people. A Finding explains an unclear one. */
    private RunAnswers answer(String option, long... people) {
        return answer(option, List.of(quote(FIRST, ada)), people);
    }

    private RunAnswers answer(String option, List<Proof> evidence, long... people) {
        return answer(FIRST, option, evidence, people);
    }

    private RunAnswers answer(Place place, String option, List<Proof> evidence, long... people) {
        var criterion = workflow.criterion("comment-clarity");
        boolean unclear = option.equals("unclear");
        var answer = new Answer(
                UUID.randomUUID(),
                criterion.id(),
                criterion.versionId(),
                "RUBRIC",
                place,
                null,
                "ANSWERED",
                null,
                option,
                null,
                null,
                null,
                start,
                LongStream.of(people).boxed().toList(),
                List.of(new Output(
                        "MODEL", "judge", null, "call", "ANSWERED", option, null, null, 0.9, 0.8, List.of(0.2, 0.8))),
                evidence,
                unclear ? List.of(1) : List.of());
        var claim = new Claim(
                1,
                null,
                "NEGATIVE",
                "ACTIVE",
                "The comment does not say what to change.",
                "MINOR",
                "The reader has to guess.",
                List.of(scenario.practice().getSlug()),
                List.of(scenario.practice().getSlug()),
                List.of(quote(place, ada).asSubject()));
        var digests = new HashMap<Spot, String>();
        for (var read : text.keySet())
            digests.put(
                    new Spot(scenario.item().getId(), Objects.requireNonNull(read.partType()), read.partKey()),
                    digest(read));
        return new RunAnswers(
                List.of(new Coverage(criterion.id(), criterion.versionId(), true, List.of(place), List.of())),
                List.of(answer),
                unclear ? List.of(claim) : List.of(),
                digests);
    }

    private boolean admit(Review review, RunAnswers answers) {
        return transaction(() -> admitted(review, answers));
    }

    private boolean admitted(Review review, RunAnswers answers) {
        var at = Instant.now();
        var run = data.run(workspace, review.getId(), at, at, null);
        items.lock(workspace, scenario.item().getId());
        return checks.admit(
                new CriterionChecks.By(
                        workspace,
                        review.getId(),
                        run,
                        "review-comments",
                        workflow.version(),
                        scenario.item().getId(),
                        Objects.requireNonNull(review.getItemVersion()),
                        review.getOrderedAt(),
                        at),
                answers,
                at);
    }

    private record Row(
            UUID id,
            UUID review,
            String option,
            @Nullable String end,
            @Nullable UUID replaces) {}

    private List<Row> stored() {
        return transaction(() -> jdbc.query(
                """
                SELECT id,review_id,option_key,end_reason,replaces_id FROM reviews.review_check WHERE item_id=?
                ORDER BY recorded_at,ended_at NULLS LAST
                """,
                (row, _) -> new Row(
                        row.getObject(1, UUID.class),
                        row.getObject(2, UUID.class),
                        row.getString(3),
                        row.getString(4),
                        row.getObject(5, UUID.class)),
                scenario.item().getId()));
    }

    private Row inForce() {
        return stored().stream().filter(one -> one.end() == null).findFirst().orElseThrow();
    }

    private List<Long> people(UUID check) {
        return transaction(() -> jdbc.queryForList(
                "SELECT provider_user_id FROM reviews.check_person WHERE check_id=? ORDER BY 1", Long.class, check));
    }

    private UUID explaining(UUID check) {
        return transaction(() -> Objects.requireNonNull(jdbc.queryForObject(
                "SELECT finding_version_id FROM reviews.check_finding WHERE check_id=?", UUID.class, check)));
    }

    private List<String> findingStates() {
        return transaction(
                () -> jdbc.queryForList("""
                SELECT v.number||' '||v.state FROM reviews.finding_version v JOIN reviews.finding f ON f.id=v.finding_id
                WHERE f.item_id=? ORDER BY v.recorded_at,v.number
                """, String.class, scenario.item().getId()));
    }

    private UUID dispute(UUID check, String about) {
        var id = UUID.randomUUID();
        transaction(() -> {
            checks.dispute(
                    workspace,
                    new CriterionChecks.Dispute(
                            id, check, null, about, "It names the line.", account, List.of(quote(SECOND, ben))),
                    Instant.now());
            return id;
        });
        return id;
    }

    private void correct(UUID dispute, Correction correction, UUID... withdrawn) {
        transaction(() -> {
            items.lock(workspace, scenario.item().getId());
            checks.decide(
                    workspace,
                    new CriterionChecks.Ruling(
                            dispute,
                            "CORRECTED",
                            "The line is the thing to change.",
                            account,
                            correction,
                            List.of(withdrawn)),
                    Instant.now());
            return true;
        });
    }

    /** The same answers, whose Finding states the earlier one again. */
    private static RunAnswers naming(RunAnswers said, UUID known) {
        var claim = said.claims().getFirst();
        return new RunAnswers(
                said.coverage(),
                said.answers(),
                List.of(new Claim(
                        claim.number(),
                        known,
                        claim.kind(),
                        claim.state(),
                        claim.statement(),
                        claim.severity(),
                        claim.explanation(),
                        claim.basis(),
                        claim.learning(),
                        claim.evidence())),
                said.digests());
    }

    private static Correction says(String option) {
        return new Correction.Answered("ANSWERED", null, option, null, null);
    }

    @Test
    void shouldKeepWhatEachReviewAnsweredAndContinueItsFinding() {
        admit(review(1), answer("unclear", ada));
        var first = inForce();
        assertThat(people(first.id())).containsExactly(ada);
        admit(review(2), naming(answer("unclear", ada), told().getFirst()));
        assertThat(inForce().replaces()).isEqualTo(first.id());
        assertThat(findingStates()).containsExactly("1 ACTIVE", "2 ACTIVE");
        admit(review(3), answer("clear", ada));
        // Another answer says nothing about the Finding. Only a run that looked at it again, or a person, ends it.
        assertThat(findingStates()).containsExactly("1 ACTIVE", "2 ACTIVE");
        assertThat(stored()).extracting(Row::end).containsExactly("REPLACED", "REPLACED", null);
        assertThat(transaction(() -> jdbc.queryForMap("""
                SELECT evaluator_name AS name,cardinality(probabilities) AS probabilities FROM reviews.evaluator_output
                WHERE check_id=?
                """, first.id())))
                .containsEntry("name", "judge")
                .containsEntry("probabilities", 2);
    }

    @Test
    void shouldStoreNothingOfARunThatNamesAnUnknownFinding() {
        var unknown = naming(answer("unclear", ada), UUID.randomUUID());
        assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> admit(review(1), unknown));
        assertThat(stored()).isEmpty();
    }

    @Test
    void shouldReplaceNothingWithAnOlderReviewThatEndsLast() {
        var older = review(1);
        admit(review(2), answer("clear", ada));
        var current = inForce();
        admit(older, answer("unclear", ada));
        assertThat(inForce()).isEqualTo(current);
        assertThat(stored())
                .hasSize(2)
                .filteredOn(one -> one.review().equals(older.getId()))
                .singleElement()
                .satisfies(one -> assertThat(one.end()).isEqualTo("REPLACED"));
        assertThat(findingStates()).isEmpty();
    }

    @Test
    void shouldLeaveTheAnswerOfTheLaterReviewInForceWhenTwoReviewsEndAtOnce() {
        for (boolean olderFirst : List.of(true, false)) {
            publishAgain();
            var older = review(1);
            var later = review(2);
            var one = new Object() {
                Tx<Boolean> of(Review review, String option) {
                    return Tx.stopping(() -> admit(review, answer(option, ada)), "review_coverage");
                }
            };
            var outcome = olderFirst
                    ? meetings.meet(one.of(older, "unclear"), Tx.running(() -> admit(later, answer("clear", ada))))
                    : meetings.meet(one.of(later, "clear"), Tx.running(() -> admit(older, answer("unclear", ada))));
            assertThat(outcome.secondWaited()).isTrue();
            assertThat(inForce().review()).isEqualTo(later.getId());
            assertThat(stored()).hasSize(2);
        }
    }

    private void publishAgain() {
        publish();
    }

    @Test
    void shouldLetTheAnswerOfAPersonStandUntilTheWorkChanges() {
        admit(review(1), answer("unclear", ada));
        var explains = explaining(inForce().id());
        assertThatExceptionOfType(IllegalArgumentException.class)
                .isThrownBy(() -> correct(dispute(inForce().id(), "ANSWER"), says("clear"), UUID.randomUUID()));
        correct(dispute(inForce().id(), "ANSWER"), says("clear"), explains);
        var corrected = inForce();
        assertThat(corrected.option()).isEqualTo("clear");
        assertThat(people(corrected.id())).containsExactly(ada);
        assertThat(findingStates()).containsExactly("1 ACTIVE", "2 WITHDRAWN");

        var told =
                transaction(() -> checks.corrections(workspace, scenario.item().getId(), "review-comments"));
        assertThat(told).singleElement().satisfies(one -> {
            assertThat(one.told().path("answer").asString()).isEqualTo("Clear");
            assertThat(one.told().path("reason").asString()).isEqualTo("The line is the thing to change.");
            // The evidence of the replaced answer, and the place that the person pointed at.
            assertThat(one.told().path("evidence")).hasSize(2);
            assertThat(one.people()).hasSize(2);
        });

        var same = review(2);
        admit(same, answer("unclear", ada));
        assertThat(inForce()).isEqualTo(corrected);
        assertThat(transaction(() -> jdbc.queryForObject(
                        "SELECT corrected_check_id FROM reviews.review_not_checked WHERE review_id=? AND reason='CORRECTION_STANDS'",
                        UUID.class,
                        same.getId())))
                .isEqualTo(corrected.id());
        // The Finding only explained the answer that did not come into force.
        assertThat(findingStates()).containsExactly("1 ACTIVE", "2 WITHDRAWN");
        // The evidence that the person pointed at now says something else.
        text.put(SECOND, "Never mind.");
        admit(review(3), answer("unclear", ada));
        assertThat(inForce().replaces()).isEqualTo(corrected.id());
    }

    @Test
    void shouldKeepAPersonAwayFromEveryLaterAnswerAfterACorrection() {
        admit(review(1), answer("unclear", ada, ben));
        correct(dispute(inForce().id(), "PERSON"), new Correction.About(List.of(ada)));
        assertThat(people(inForce().id())).containsExactly(ada);
        // Nobody withdrew the Finding, and the answer of the run stays.
        assertThat(findingStates()).containsExactly("1 ACTIVE");
        assertThat(transaction(() -> jdbc.queryForMap("""
                SELECT (SELECT count(*) FROM reviews.finding_basis b WHERE b.finding_version_id=v.id) AS basis,
                  (SELECT count(*) FROM reviews.finding_learning l WHERE l.finding_version_id=v.id) AS learning,
                  (SELECT e.part_key FROM reviews.evidence e WHERE e.finding_version_id=v.id AND e.is_subject) AS about
                FROM reviews.finding_version v WHERE v.id=?
                """, explaining(inForce().id()))))
                .containsEntry("basis", 1L)
                .containsEntry("learning", 1L)
                .containsEntry("about", "1");
        for (int hour = 2; hour < 4; hour++) {
            admit(review(hour), answer(hour == 2 ? "clear" : "unclear", ada, ben));
            assertThat(inForce().option()).isEqualTo(hour == 2 ? "clear" : "unclear");
            assertThat(people(inForce().id())).containsExactly(ada);
        }
    }

    @Test
    void shouldDecideADisputeOnceAndOnlyAboutTheSameAnswer() {
        admit(review(1), answer("unclear", ada));
        var first = dispute(inForce().id(), "ANSWER");
        var second = dispute(inForce().id(), "ANSWER");
        // A later review gave the same answer, so the objection is still about what stands now.
        admit(review(2), answer("unclear", ada));
        correct(first, says("clear"));
        assertThat(inForce().option()).isEqualTo("clear");
        assertThatIllegalStateException().isThrownBy(() -> correct(first, says("clear")));
        assertThatIllegalStateException().isThrownBy(() -> correct(second, says("clear")));
        assertThat(stored()).hasSize(3);
    }

    @Test
    void shouldFollowADuplicateOnlyWhileTheOtherFindingIsActive() {
        admit(review(1), answer("clear", ada));
        var kept = finding();
        var twin = finding();
        var third = finding();
        duplicate(twin, kept);
        assertThat(told()).containsExactlyInAnyOrder(kept, third);
        assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> duplicate(third, twin));
        assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> duplicate(kept, third));
        transaction(() -> jdbc.update("""
                INSERT INTO reviews.finding_version(id,workspace_id,finding_id,kind,number,item_version,state,statement)
                VALUES (gen_random_uuid(),?,?,'POSITIVE',2,'v1','WITHDRAWN','Good.')
                """, workspace, kept));
        // The run also gets the withdrawn one, so that it does not say it again.
        assertThat(told()).containsExactlyInAnyOrder(kept, twin, third);
    }

    @Test
    void shouldEraseWhatWasFoundInAnItemAndOnlyTheWordsThatOtherWorkQuotes() {
        admit(review(1), answer("unclear", ada));
        dispute(inForce().id(), "ANSWER");
        var erased = scenario;
        var other = data.onOtherWork(scenario);
        scenario = other;
        admit(review(1), answer("unclear", ada));
        var quoting = inForce().id();
        long gone = erased.item().getId();
        transaction(() -> jdbc.update(
                "UPDATE reviews.evidence SET item_id=? WHERE workspace_id=? AND item_id=?",
                gone,
                workspace,
                other.item().getId()));

        long elsewhere = data.scenario().workspace().getId();
        transactions.executeWithoutResult(_ -> checks.erase(elsewhere, List.of(gone)));
        scenario = erased;
        assertThat(stored()).hasSize(1);

        transaction(() -> checks.erase(workspace, List.of(gone)));
        assertThat(stored()).isEmpty();
        assertThat(findingStates()).isEmpty();
        scenario = other;
        assertThat(inForce().id()).isEqualTo(quoting);
        assertThat(findingStates()).containsExactly("1 ACTIVE");
        assertThat(transaction(() -> jdbc.queryForList(
                        "SELECT coalesce(quote,quote_before) FROM reviews.evidence WHERE workspace_id=?",
                        String.class,
                        workspace)))
                .isNotEmpty()
                .containsOnlyNulls();
    }

    @Test
    void shouldKeepTheAnswerWithoutThePersonAndTheirWordsAfterAnErasure(
            @Autowired ReviewPeoplePersonDataCatalog catalog) {
        admit(review(0), answer("unclear", ada, ben));
        var check = inForce().id();
        var dispute = dispute(check, "ANSWER");
        correct(dispute, says("clear"));
        // Ada has no account, so only the identity finds the rows.
        var author = new PersonScope(null, List.of(identity(ada)), List.of());

        assertThat(erase(catalog, "check_person", author))
                .anySatisfy(row -> assertThat(row.path("answer").asString()).isEqualTo("Unclear"));
        assertThat(erase(catalog, "evidence_person", author))
                .isNotEmpty()
                .allSatisfy(row -> assertThat(row.path("quote").asString()).isEqualTo("Fix this."));

        assertThat(people(check)).containsExactly(ben);
        assertThat(stored()).extracting(Row::option).containsExactly("unclear", "clear");
        assertThat(quotes()).containsExactly("Return early.");

        var admin = new PersonScope(account, List.of(), List.of());
        assertThat(erase(catalog, "dispute_created_actor", admin)).hasSize(1);
        assertThat(erase(catalog, "dispute_decided_actor", admin)).hasSize(1);
        assertThat(erase(catalog, "evaluator_output_actor", admin)).hasSize(1);
        assertThat(transaction(() -> jdbc.queryForList("""
                SELECT num_nonnulls(created_by_id,decided_by_id)||' '||decision||' '||coalesce(reason,'-')||' '||decision_reason
                FROM reviews.dispute WHERE id=?
                """, String.class, dispute)))
                .containsExactly("0 CORRECTED - [erased]");
    }

    @Test
    void shouldEraseTheSameWorkInEachWorkspaceThatATransactionNames() {
        var erased = new ArrayList<Scenario>();
        for (int i = 0; i < 2; i++) {
            admit(review(0), answer("unclear", ada));
            erased.add(scenario);
            enter(data.inAnotherWorkspace(scenario));
        }
        admit(review(0), answer("unclear", ada));
        var before = rowsOf(workspace);
        assertThat(before).containsEntry("review_check", 1L).containsEntry("finding", 1L);

        transactions.executeWithoutResult(_ -> {
            for (var one : erased)
                assertThat(checks.erase(
                                one.workspace().getId(), List.of(one.item().getId())))
                        .isPositive();
        });

        assertThat(erased)
                .allSatisfy(one -> assertThat(rowsOf(one.workspace().getId()))
                        .containsEntry("review_check", 0L)
                        .containsEntry("finding", 0L));
        assertThat(rowsOf(workspace)).isEqualTo(before);
    }

    @Test
    void shouldPurgeTheReviewsAndCriteriaOfOneWorkspaceOnly(@Autowired WorkspaceLifecycleService workspaces) {
        ended();
        dispute(inForce().id(), "ANSWER");
        var purged = scenario;
        enter(data.inAnotherWorkspace(scenario));
        ended();
        var before = rowsOf(workspace);
        assertThat(before).containsEntry("criterion", 1L).containsEntry("finding", 1L);

        purgeIdle(workspaces, purged.workspace().getWorkspaceSlug());

        assertThat(rowsOf(purged.workspace().getId()).values()).containsOnly(0L);
        assertThat(rowsOf(workspace)).isEqualTo(before);
    }

    /** A complete Review with one answer and its Finding. */
    private void ended() {
        var review = review(0);
        admit(review, answer("unclear", ada));
        jdbc.update("UPDATE review SET status='COMPLETE',completed_at=now() WHERE id=?", review.getId());
    }

    @Test
    void shouldReplaceOnlyTheWordsOfAPersonInTheTextOfAnAnswer(@Autowired AnswerText words) {
        admit(review(0), answer("unclear", ada));
        dispute(inForce().id(), "ANSWER");
        var mine = new ArrayList<String>();
        transaction(() -> {
            words.writtenBy(workspace, null, List.of(identity(ada)), mine::add);
            return true;
        });
        assertThat(mine).isNotEmpty().containsOnly("Fix this.");

        UnaryOperator<String> redact =
                text -> text.replace("Fix this.", "[erased]").replace("the line", "[erased]");
        assertThat(transaction(() -> words.replace(workspace, redact))).isPositive();

        assertThat(quotes()).containsExactly("Return early.");
        assertThat(transaction(() -> jdbc.queryForList(
                        "SELECT reason FROM reviews.dispute WHERE workspace_id=?", String.class, workspace)))
                .containsExactly("It names [erased].");
        assertThat(transaction(() -> words.replace(workspace, redact))).isZero();
    }

    @Test
    void shouldStoreAPathOfTheLongestKeyAndNameALongerOneOnlyAsNotChecked() {
        // Random text, because PostgreSQL compresses a repeated one. Each of these characters has three bytes.
        var key = "x"
                + new Random(7)
                        .ints(341, 0x4e00, 0x9fff)
                        .mapToObj(Character::toString)
                        .collect(Collectors.joining());
        assertThat(key.getBytes(StandardCharsets.UTF_8)).hasSize(1024);
        var path = new Place("changed_file", key);
        text.put(path, "return;");
        var said = answer(path, "clear", List.of(quote(path, ada)), ada);
        var all = said.coverage().getFirst();
        var partial = new RunAnswers(
                List.of(new Coverage(
                        all.criterionId(),
                        all.criterionVersionId(),
                        false,
                        List.of(path, Place.ITEM),
                        List.of(new Left(Place.ITEM, Gap.TOO_LARGE)))),
                said.answers(),
                said.claims(),
                said.digests());

        admit(review(0), partial);

        assertThat(transaction(() -> jdbc.queryForList(
                        "SELECT part_key FROM reviews.review_check WHERE item_id=?",
                        String.class,
                        scenario.item().getId())))
                .containsExactly(key);
        assertThat(transaction(() -> jdbc.queryForList(
                        "SELECT reason FROM reviews.review_not_checked WHERE item_id=?",
                        String.class,
                        scenario.item().getId())))
                .containsExactly("TOO_LARGE");
    }

    private PersonIdentity identity(long person) {
        return transaction(() -> jdbc.queryForObject(
                "SELECT server_id,provider_user_key FROM provider_user WHERE id=?",
                (row, _) -> new PersonIdentity(row.getLong(1), row.getString(2), null),
                person));
    }

    /** Exports the rows of the person, erases them, and returns what was exported. */
    private List<JsonNode> erase(ReviewPeoplePersonDataCatalog catalog, String name, PersonScope person) {
        var store = catalog.contributors().stream()
                .filter(one -> one.store().equals(name))
                .findFirst()
                .orElseThrow();
        return Objects.requireNonNull(transactions.execute(_ -> {
            owners.ofPerson(person.accountId(), person.identities());
            var rows = store.select(person);
            var exported = PersonDataBundles.records(store, rows, person);
            assertThat(store.erase(rows, person)).isPositive();
            assertThat(store.select(person).rows()).isEmpty();
            return List.copyOf(exported);
        }));
    }

    private List<String> quotes() {
        return transaction(() -> jdbc.queryForList("""
                SELECT DISTINCT quote FROM reviews.evidence WHERE workspace_id=? AND quote IS NOT NULL
                """, String.class, workspace));
    }

    @Test
    void shouldShowTheAnswersToWhoCanOpenTheWorkAndLetAnAdminCorrectOne(
            @Autowired MonitoredPullRequestData monitored, @Autowired WebTestClient http) {
        long elsewhere = data.onOtherWork(scenario).item().getId();
        scenario = monitored.of(scenario);
        var review = transaction(() -> review(1));
        var closed = new Proof(
                "LOCATION",
                false,
                elsewhere,
                "v1",
                null,
                null,
                null,
                1,
                1,
                "Hidden words.",
                null,
                null,
                null,
                null,
                null,
                null,
                List.of());
        var said = answer("unclear", List.of(quote(FIRST, ada), closed), ada);
        var first = said.answers().getFirst();
        admit(review, said);
        String member = "mock-jwt-member-" + data.member(workspace).getId();
        String admin = ReviewIntegrationData.memberToken(scenario);
        String reviews = reviews();
        String answers = reviews + review.getId() + "/answers";
        // Nobody could prove yet who can open the work.
        get(http, member, answers).expectStatus().isNotFound().expectBody(Void.class);
        openToMembers();
        get(http, member, answers)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.criteria[0].question")
                .isEqualTo("Does the comment say what to change?")
                .jsonPath("$.criteria[0].options[0].interpretation")
                .isEqualTo("NOT_MET")
                .jsonPath("$.criteria[0].checks[0].optionKey")
                .isEqualTo("unclear")
                .jsonPath("$.criteria[0].checks[0].people[0].name")
                .isEqualTo("ada")
                .jsonPath("$.criteria[0].checks[0].evidence[0].quote")
                .isEqualTo("Fix this.")
                .jsonPath("$.criteria[0].checks[0].evidence[1].open")
                .isEqualTo(false)
                .jsonPath("$.criteria[0].checks[0].evidence[1].quote")
                .doesNotExist()
                .jsonPath("$.findings[0].explains[0]")
                .isEqualTo(first.id().toString())
                .jsonPath("$.findings[0].partKey")
                .isEqualTo("1")
                .jsonPath("$.findings[0].basis[0].slug")
                .isEqualTo(scenario.practice().getSlug());

        send(http, HttpMethod.POST, member, reviews + "disputes", """
                {"target":"%s","about":"CLAIM","reason":"It names the line."}""".formatted(first.id()))
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        send(http, HttpMethod.POST, member, reviews + "disputes", """
                {"target":"%s","about":"ANSWER","reason":"It names the line."}""".formatted(first.id()))
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);
        var dispute = transaction(() -> Objects.requireNonNull(
                jdbc.queryForObject("SELECT id FROM reviews.dispute WHERE check_id=?", UUID.class, first.id())));
        String decision = """
                {"decision":"CORRECTED","reason":"The line is the thing to change.",
                 "answer":{"status":"ANSWERED","optionKey":"clear"},"withdrawnFindings":["%s"]}
                """.formatted(explaining(first.id()));
        send(http, HttpMethod.PATCH, member, reviews + "disputes/" + dispute, decision)
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        send(http, HttpMethod.PATCH, admin, reviews + "disputes/" + dispute, decision)
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        send(http, HttpMethod.PATCH, admin, reviews + "disputes/" + dispute, decision)
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("This dispute changed after you opened it. Look at it again.");
        http.delete()
                .uri(reviews + "disputes/" + dispute)
                .headers(h -> h.setBearerAuth(member))
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody(Void.class);
        get(http, member, answers)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.criteria[0].checks.length()")
                .isEqualTo(1)
                .jsonPath("$.criteria[0].checks[0].optionKey")
                .isEqualTo("clear")
                .jsonPath("$.criteria[0].checks[0].fromPerson")
                .isEqualTo(true)
                .jsonPath("$.criteria[0].checks[0].before.optionKey")
                .isEqualTo("unclear")
                .jsonPath("$.criteria[0].checks[0].disputes[0].own")
                .isEqualTo(true)
                .jsonPath("$.criteria[0].checks[0].disputes[0].decision")
                .isEqualTo("CORRECTED")
                .jsonPath("$.findings[0].state")
                .isEqualTo("WITHDRAWN")
                .jsonPath("$.findings[0].explains.length()")
                .isEqualTo(1);
    }

    @Test
    void shouldShowWhoDisputedAndWhyToEveryReaderUntilTheAuthorTakesItBack(
            @Autowired MonitoredPullRequestData monitored, @Autowired WebTestClient http) {
        scenario = monitored.of(scenario);
        var review = transaction(() -> review(1));
        admit(review, answer("unclear", List.of(quote(FIRST, ada)), ada));
        openToMembers();
        String author = "mock-jwt-member-" + data.member(workspace).getId();
        String other = "mock-jwt-member-" + data.member(workspace).getId();
        String admin = ReviewIntegrationData.memberToken(scenario);
        String path = review.getId() + "/answers";
        send(http, HttpMethod.POST, author, reviews() + "disputes", """
                {"target":"%s","about":"ANSWER","reason":"It names the line."}""".formatted(
                                inForce().id()))
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);

        var own = onlyDispute(http, author, path);
        assertThat(own.own()).isTrue();
        for (String reader : List.of(other, admin)) {
            var seen = onlyDispute(http, reader, path);
            assertThat(seen.own()).isFalse();
            assertThat(seen.reason()).isEqualTo("It names the line.");
            assertThat(seen.author()).isNotNull().isEqualTo(own.author());
        }

        String dispute = reviews() + "disputes/" + own.id();
        for (String stranger : List.of(other, admin))
            http.delete()
                    .uri(dispute)
                    .headers(h -> h.setBearerAuth(stranger))
                    .exchange()
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
        http.delete()
                .uri(dispute)
                .headers(h -> h.setBearerAuth(author))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        assertThat(read(http, other, path, ReviewAnswersDTO.class)
                        .criteria()
                        .getFirst()
                        .checks()
                        .getFirst()
                        .disputes())
                .isEmpty();
    }

    private DisputeDTO onlyDispute(WebTestClient http, String token, String path) {
        var checks = read(http, token, path, ReviewAnswersDTO.class)
                .criteria()
                .getFirst()
                .checks();
        assertThat(checks.getFirst().disputes()).hasSize(1);
        return checks.getFirst().disputes().getFirst();
    }

    @Test
    void shouldShowNoKeyAndNoRequirementOfWorkThatTheReaderCannotOpen(
            @Autowired MonitoredPullRequestData monitored, @Autowired WebTestClient http) {
        long elsewhere = data.onOtherWork(scenario).item().getId();
        scenario = monitored.of(scenario);
        String words = "Use glpat-" + "a1B2c3D4e5F6g7H8i9J0 here.";
        text.put(FIRST, words);
        var review = transaction(() -> review(1));
        var given = answer("clear", ada);
        var open = given.answers().getFirst();
        admit(
                review,
                new RunAnswers(
                        given.coverage(),
                        List.of(
                                measured(open, scenario.item().getId(), words),
                                measured(open, elsewhere, "It retries.")),
                        List.of(),
                        given.digests()));
        openToMembers();
        String member = "mock-jwt-member-" + data.member(workspace).getId();

        var shown = read(http, member, review.getId() + "/answers", ReviewAnswersDTO.class);

        var checks = shown.criteria().getFirst().checks();
        assertThat(checks)
                .extracting(RecordedCheckDTO::requirement)
                .containsExactlyInAnyOrder("Use glpat-*** here.", null);
        assertThat(checks)
                .flatExtracting(RecordedCheckDTO::evidence)
                .extracting(WorkEvidenceDTO::quote)
                .containsOnly("Use glpat-*** here.");
    }

    /** The same answer, measured against a sentence of this item. */
    private static Answer measured(Answer answer, long item, String sentence) {
        return new Answer(
                UUID.randomUUID(),
                answer.criterionId(),
                answer.criterionVersionId(),
                answer.answerForm(),
                answer.place(),
                new Requirement(item, "v1", CanonicalDigest.sha256Hex(sentence), sentence),
                answer.status(),
                null,
                answer.optionKey(),
                null,
                null,
                null,
                answer.occurredAt(),
                answer.people(),
                answer.outputs(),
                answer.evidence(),
                answer.claims());
    }

    @ParameterizedTest
    @ValueSource(strings = {"about", "quoted"})
    void shouldKeepAnAnswerBackWhileItsPersonIsErasedAndCloseItWhenTheReaderLosesAccess(
            String person, @Autowired MonitoredPullRequestData monitored, @Autowired WebTestClient http) {
        scenario = monitored.of(scenario);
        var review = transaction(() -> review(1));
        admit(review, answer("unclear", List.of(quote(FIRST, ada)), ben));
        openToMembers();
        String member = "mock-jwt-member-" + data.member(workspace).getId();
        String path = review.getId() + "/answers";
        var shown = read(http, member, path, ReviewAnswersDTO.class);
        assertThat(shown.criteria().getFirst().checks()).hasSize(1);
        assertThat(shown.findings()).hasSize(1);

        var erased = identity(person.equals("about") ? ben : ada);
        jdbc.update("""
                INSERT INTO identity_restriction(id,server_id,provider_user_key,provider_team_id,kind)
                VALUES (gen_random_uuid(),?,?,'','ERASED')
                """, erased.serverId(), erased.subject());
        var during = read(http, member, path, ReviewAnswersDTO.class);
        assertThat(during.criteria())
                .singleElement()
                .satisfies(one -> assertThat(one.checks()).isEmpty());
        assertThat(during.findings()).isEmpty();

        assertThat(jdbc.update("""
                UPDATE github.connected_repository SET visibility_class='RESTRICTED',proof_state='PENDING',
                    proof_reason='LISTING_INCOMPLETE',repository_visibility_confirmed_at=NULL,
                    public_observation_at=NULL WHERE workspace_id=?
                """, workspace)).isOne();
        get(http, member, reviews() + path).expectStatus().isNotFound().expectBody(Void.class);
    }

    /** The author of the work in the tool, who is {@link #account} here. */
    private long me() {
        return transaction(() -> Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO provider_user(server_id,provider_user_key,provider_team_id)
                SELECT server_id,provider_user_key,provider_team_id FROM identity WHERE account_id=?
                ON CONFLICT (server_id,provider_user_key,provider_team_id) DO UPDATE SET server_id=excluded.server_id
                RETURNING id
                """, Long.class, account)));
    }

    private Review found(String option, long person) {
        var review = transaction(() -> review(1));
        admit(review, answer(option, person));
        return review;
    }

    private Written written(List<Problem> problems) {
        return new Written(
                UUID.randomUUID(),
                workflow.criterion("comment-clarity").id(),
                problems.getLast().at(),
                problems.stream().map(Problem::check).collect(Collectors.toSet()));
    }

    /** Reads that a request makes after its membership check, in the workspace that the request binds. */
    @Nested
    class InARequest implements ServiceWorkspace {
        @Override
        public long serviceWorkspaceId() {
            return workspace;
        }

        @Test
        void shouldCallOnlyWorkThatDoesNotMeetTheQuestionAProblemAndEndItAfterThreeCleanPieces(
                @Autowired MonitoredPullRequestData monitored, @Autowired CriterionAnswers answered) {
            scenario = monitored.of(scenario);
            workflow = published.publish(
                    workspace,
                    "review-comments",
                    2,
                    CRITERIA.replace("the-practice", scenario.practice().getSlug())
                            .replace("""
                            {"key":"clear",""", """
                            {"key":"partly","label":"Partly","description":"In part.","interpretation":"PARTLY_MET"},
                            {"key":"clear","""));
            openToMembers();
            long criterion = workflow.criterion("comment-clarity").id();
            long me = me();
            var first = found("unclear", me);
            var problems = answered.problems(workspace, account, criterion, start);
            assertThat(problems).singleElement().satisfies(problem -> {
                assertThat(problem.review()).isEqualTo(first.getId());
                assertThat(problem.item()).isEqualTo(scenario.item().getId());
                assertThat(problem.version())
                        .isEqualTo(workflow.criterion("comment-clarity").versionId());
                assertThat(problem.question()).isEqualTo("Does the comment say what to change?");
                assertThat(problem.answer()).isEqualTo("Unclear");
                assertThat(problem.backfill()).isFalse();
                assertThat(problem.findings())
                        .extracting(Conclusion::statement)
                        .containsExactly("The comment does not say what to change.");
            });
            long version = problems.getFirst().version();
            assertThat(answered.questions(workspace, List.of(version))).containsExactly(entry(version, question()));
            var written = written(problems);
            Supplier<Course> course = () -> Objects.requireNonNull(
                    answered.courses(workspace, account, List.of(written)).get(written.id()));
            assertThat(course.get()).isEqualTo(new Course(problems, Set.of(), List.of(), null, null));

            // Work that meets it in part is no problem and not clean. Work that somebody asked about shows no habit.
            scenario = monitored.another(scenario);
            found("partly", me);
            scenario = monitored.another(scenario);
            var asked = transaction(
                    () -> data.activeReview(scenario, account, ReviewStatus.RUNNING, start.plusSeconds(3600), account));
            admit(asked, answer("clear", me));
            assertThat(answered.problems(workspace, account, criterion, start)).isEqualTo(problems);
            assertThat(course.get().clean()).isEmpty();

            // A problem starts the count again.
            for (var option : List.of("clear", "clear", "unclear", "clear", "clear")) {
                scenario = monitored.another(scenario);
                found(option, me);
            }
            assertThat(answered.problems(workspace, account, criterion, start)).hasSize(2);
            assertThat(course.get().clean()).hasSize(2);
            assertThat(course.get().resolvedAt()).isNull();
            scenario = monitored.another(scenario);
            var last = found("clear", me);
            var end = Objects.requireNonNull(course.get().resolvedAt());
            assertThat(course.get().clean().getLast().review()).isEqualTo(last.getId());

            // Neither a later problem nor later clean work moves the end.
            for (var option : List.of("unclear", "clear")) {
                scenario = monitored.another(scenario);
                found(option, me);
            }
            assertThat(course.get().resolvedAt()).isEqualTo(end);
            assertThat(course.get().problems()).isEqualTo(problems);
        }

        @Test
        void shouldCloseAProblemThatWasCorrectedOrThatThePersonCanNoLongerOpen(
                @Autowired MonitoredPullRequestData monitored,
                @Autowired CriterionAnswers answered,
                @Autowired CriterionAnswersRepository rows) {
            scenario = monitored.of(scenario);
            openToMembers();
            long criterion = workflow.criterion("comment-clarity").id();
            long me = me();
            var mine = scenario;
            scenario = monitored.another(mine);
            found("unclear", ben);
            scenario = mine;
            var review = found("unclear", me);
            var problems = answered.problems(workspace, account, criterion, start);
            assertThat(problems).hasSize(1);
            var check = problems.getFirst().check();
            var at = problems.getFirst().at();
            assertThat(transaction(() -> rows.found(workspace, review.getId(), at)))
                    .containsExactly(new CriterionAnswersRepository.Found(account, criterion, check));
            assertThat(answered.problems(
                            workspace,
                            Objects.requireNonNull(data.member(workspace).getId()),
                            criterion,
                            start))
                    .isEmpty();
            assertThat(answered.problems(workspace, account, criterion, at.plusSeconds(1)))
                    .isEmpty();

            var written = written(problems);
            Supplier<Course> course = () -> Objects.requireNonNull(
                    answered.courses(workspace, account, List.of(written)).get(written.id()));
            var gone = new Course(List.of(), Set.of(check), List.of(), null, null);
            closeToMembers();
            assertThat(course.get()).isEqualTo(gone);
            assertThat(answered.problems(workspace, account, criterion, start)).isEmpty();
            openToMembers();
            assertThat(course.get().problems()).isEqualTo(problems);

            correct(dispute(check, "ANSWER"), says("clear"));
            assertThat(course.get()).isEqualTo(gone);
            assertThat(answered.problems(workspace, account, criterion, start)).isEmpty();

            // The work is as old as before, so it is no new problem.
            var now = Instant.now();
            correct(dispute(inForce().id(), "ANSWER"), says("unclear"));
            assertThat(answered.problems(workspace, account, criterion, start))
                    .singleElement()
                    .satisfies(problem -> assertThat(problem.at()).isEqualTo(at));
            assertThat(answered.problems(workspace, account, criterion, now)).isEmpty();
        }

        @Test
        void shouldDisputeWhatExplainsEachProblemUntilThePersonTakesItBack(
                @Autowired MonitoredPullRequestData monitored,
                @Autowired CriterionAnswers answered,
                @Autowired ReviewAnswersService answers) {
            scenario = monitored.of(scenario);
            openToMembers();
            long criterion = workflow.criterion("comment-clarity").id();
            long me = me();
            found("unclear", me);
            var bare = inForce().id();
            transaction(() -> jdbc.update("DELETE FROM reviews.check_finding WHERE check_id=?", bare));
            scenario = monitored.another(scenario);
            var review = found("unclear", me);
            var explained = inForce().id();
            var written = written(answered.problems(workspace, account, criterion, start));
            Supplier<@Nullable Disagreement> said =
                    () -> Objects.requireNonNull(answered.courses(workspace, account, List.of(written))
                                    .get(written.id()))
                            .disagreement();
            Supplier<List<String>> about = () -> transaction(() -> jdbc.queryForList(
                    "SELECT about FROM reviews.dispute WHERE workspace_id=? ORDER BY created_at,about",
                    String.class,
                    workspace));

            long other = Objects.requireNonNull(data.member(workspace).getId());
            answered.disagree(workspace, other, Set.of(bare, explained), "This is not my work.");
            assertThat(about.get()).isEmpty();

            answered.disagree(workspace, account, Set.of(explained), "It says what to change.");
            assertThat(said.get())
                    .as("the text still rests on the other problem")
                    .isNull();
            answered.disagree(workspace, account, Set.of(bare, explained), null);
            answered.disagree(workspace, account, Set.of(bare, explained), null);
            assertThat(about.get()).containsExactly("CLAIM", "ANSWER");
            assertThat(Objects.requireNonNull(said.get()).reason()).isEqualTo("It says what to change.");

            assertThat(answers.read(workspace, other, review.getId())
                            .findings()
                            .getFirst()
                            .disputes())
                    .singleElement()
                    .satisfies(one -> assertThat(one.reason()).isEqualTo("It says what to change."));

            answered.agree(workspace, account, Set.of(bare, explained));
            assertThat(about.get()).isEmpty();
            assertThat(said.get()).isNull();
        }

        @Test
        void shouldCountAPieceOfWorkOnceByTheAnswersThatStandNow(
                @Autowired MonitoredPullRequestData monitored, @Autowired CheckSummaries summaries) {
            scenario = monitored.of(scenario);
            openToMembers();
            long me = me();
            Supplier<List<Summary>> mine = () -> summaries.read(workspace, account, new Scope(true, null), start);

            // Five comments, of which one is unclear.
            var places = LongStream.rangeClosed(1, 5)
                    .mapToObj(number -> new Place("comment", Long.toString(number)))
                    .toList();
            for (var place : places) text.put(place, "Comment " + place.partKey());
            var said = places.stream()
                    .map(place ->
                            answer(place, place.equals(FIRST) ? "unclear" : "clear", List.of(quote(place, ada)), me))
                    .toList();
            var criterion = workflow.criterion("comment-clarity");
            admit(
                    transaction(() -> review(1)),
                    new RunAnswers(
                            List.of(new Coverage(criterion.id(), criterion.versionId(), true, places, List.of())),
                            said.stream().flatMap(one -> one.answers().stream()).toList(),
                            said.getFirst().claims(),
                            said.getFirst().digests()));
            assertThat(mine.get()).containsExactly(summary(0, 1, 0, null));

            // A person decides the unclear one, and the next read follows.
            var unclear = stored().stream()
                    .filter(one -> "unclear".equals(one.option()))
                    .findFirst()
                    .orElseThrow();
            correct(dispute(unclear.id(), "ANSWER"), says("clear"));
            assertThat(mine.get()).containsExactly(summary(1, 0, 0, null));

            // The next version of other work replaces the version before it.
            scenario = monitored.another(scenario);
            found("unclear", me);
            assertThat(mine.get()).containsExactly(summary(1, 0, 1, null));
            admit(transaction(() -> review(2)), answer("clear", me));
            assertThat(mine.get()).containsExactly(summary(2, 0, 0, null));
            assertThat(summaries.read(
                            workspace,
                            account,
                            new Scope(true, null),
                            Instant.now().plusSeconds(1)))
                    .isEmpty();
        }

        @Test
        void shouldSummarizeForAWorkspaceAndARepositoryOnlyTheWorkThatTheReaderCanOpen(
                @Autowired MonitoredPullRequestData monitored, @Autowired CheckSummaries summaries) {
            scenario = monitored.of(scenario);
            found("clear", ben);
            scenario = monitored.elsewhere(scenario);
            openToMembers();
            found("unclear", ada);
            long repository = transaction(() -> Objects.requireNonNull(jdbc.queryForObject(
                    "SELECT parent_item_id FROM item_connection WHERE workspace_id=? AND item_id=?",
                    Long.class,
                    workspace,
                    scenario.item().getId())));
            // Of this piece in the second repository a review left out the only comment.
            scenario = monitored.another(scenario);
            var criterion = workflow.criterion("comment-clarity");
            admit(
                    transaction(() -> review(1)),
                    new RunAnswers(
                            List.of(new Coverage(
                                    criterion.id(),
                                    criterion.versionId(),
                                    false,
                                    List.of(FIRST),
                                    List.of(new Left(FIRST, Gap.TOO_LARGE)))),
                            List.of(),
                            List.of(),
                            Map.of()));

            long reader = Objects.requireNonNull(data.member(workspace).getId());
            Supplier<List<Summary>> all = () -> summaries.read(workspace, reader, new Scope(false, null), start);
            assertThat(all.get()).containsExactly(summary(1, 0, 1, 1));
            assertThat(summaries.read(workspace, reader, new Scope(false, repository), start))
                    .containsExactly(summary(0, 0, 1, 1));
            assertThat(summaries.read(workspace, reader, new Scope(true, null), start))
                    .as("the work of other people is not the reader's own")
                    .isEmpty();

            closeToMembers();
            assertThat(all.get()).isEmpty();
        }
    }

    @Test
    void shouldStartFromTheAnswersOfThePersonWhateverTheWorkspaceHolds(@Autowired QueryPlans plans) {
        for (var sql : List.of(
                CriterionAnswersRepository.MINE + "c.ended_at IS NULL",
                CheckSummaryRepository.pieces(new Scope(true, null)))) {
            var read = List.of(sql.replaceAll("(?<!:):\\w+", "?"));
            assertThat(plans.storedQueries(read)).contains("mine");
            assertThat(plans.indexScans(read))
                    .extracting(QueryPlans.IndexScan::index)
                    .contains("idx_check_person_account", "idx_check_person_provider_user")
                    .anyMatch(index -> index.contains("review_check"));
            assertThat(plans.fullScans(read)).isEmpty();
        }
    }

    private Question question() {
        long practice = Objects.requireNonNull(scenario.practice().getId());
        return new Question(
                workflow.criterion("comment-clarity").id(),
                "Does the comment say what to change?",
                List.of(practice),
                Set.of(practice),
                true);
    }

    private Summary summary(int met, int partly, int not, @Nullable Integer notChecked) {
        var status = notChecked == null ? Status.NOT_ENOUGH_YET : null;
        return new Summary(question(), met, partly, not, 0, 0, notChecked, status, null);
    }

    private void closeToMembers() {
        jdbc.update("""
                UPDATE github.connected_repository SET visibility_class='RESTRICTED',proof_state='PENDING',
                    proof_reason='LISTING_INCOMPLETE',repository_visibility_confirmed_at=NULL,public_observation_at=NULL
                WHERE workspace_id=?
                """, workspace);
    }

    private void openToMembers() {
        assertThat(jdbc.update("""
                UPDATE github.connected_repository SET visibility_class='WORKSPACE',proof_state='PROVEN',
                    proof_reason='PUBLIC_ON_PROVIDER',repository_visibility_confirmed_at=statement_timestamp(),
                    public_observation_at=statement_timestamp(),%s WHERE workspace_id=?
                """.formatted(WITH_CURRENT_ACCESS), workspace)).isPositive();
    }

    private String reviews() {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/reviews/";
    }

    private <T> T read(WebTestClient http, String token, String path, Class<T> type) {
        return Objects.requireNonNull(get(http, token, reviews() + path)
                .expectStatus()
                .isOk()
                .expectBody(type)
                .returnResult()
                .getResponseBody());
    }

    private static WebTestClient.ResponseSpec get(WebTestClient http, String token, String path) {
        return http.get().uri(path).headers(h -> h.setBearerAuth(token)).exchange();
    }

    private static WebTestClient.ResponseSpec send(
            WebTestClient http, HttpMethod method, String token, String path, String body) {
        return http.method(method)
                .uri(path)
                .headers(h -> h.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    /** A Finding of the Workflow that explains no answer, as a run reports it beside its questions. */
    private UUID finding() {
        var id = UUID.randomUUID();
        transaction(() -> {
            var run = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO review_assignment(workspace_id,review_id,run_id,workflow_version,dependencies,queued_at,
                        last_position)
                    SELECT ?,review_id,?,'{"workflow":"review-comments"}','[]',now(),0 FROM reviews.review_check
                    WHERE item_id=? LIMIT 1
                    """, workspace, run, scenario.item().getId());
            jdbc.update(
                    "INSERT INTO reviews.finding(id,workspace_id,item_id,kind) VALUES (?,?,?,'POSITIVE')",
                    id,
                    workspace,
                    scenario.item().getId());
            jdbc.update("""
                    INSERT INTO reviews.finding_version(id,workspace_id,finding_id,kind,number,run_id,item_version,state,
                        statement,explanation)
                    VALUES (?,?,?,'POSITIVE',1,?,'v1','ACTIVE','Good.','Others can build on it.')
                    """, id, workspace, id, run);
            return jdbc.update("""
                    INSERT INTO reviews.evidence(id,workspace_id,finding_version_id,ordinal,kind,item_id,version)
                    VALUES (gen_random_uuid(),?,?,0,'LOCATION',?,'v1')
                    """, workspace, id, scenario.item().getId());
        });
        return id;
    }

    private void duplicate(UUID finding, UUID of) {
        transaction(() -> {
            checks.duplicate(workspace, finding, of);
            return true;
        });
    }

    private List<UUID> told() {
        return transaction(() -> checks.findings(workspace, scenario.item().getId(), "review-comments")).stream()
                .map(one -> UUID.fromString(one.told().path("id").asString()))
                .toList();
    }
}
