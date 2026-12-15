package de.tum.cit.aet.hephaestus.practices.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.practices.model.Result;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.practices.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * A result converted from before 1.0 has no copy record, so nothing tells whose words it holds. A person's erasure
 * clears its text, and the text of its problems and marks, in each workspace where the person was active, and keeps its
 * facts. It removes the feedback converted from before 1.0 there, with its copies. The person's own converted results
 * go as before.
 */
class ConvertedResultErasureIntegrationTest extends BaseIntegrationTest {
    private static final String CONVERTED_SUMMARY = "Converted summary of the other developer";
    private static final String CONVERTED_EXPLANATION = "Converted explanation that quotes a reviewer";
    private static final String CONVERTED_FEEDBACK = "Converted feedback for the other developer";
    private static final String POSTED_COMMENT =
            "https://gitlab.converted.example/group/project/-/merge_requests/7#note_1";

    /** The facts that the erasure keeps on a converted result. */
    private static final String FACTS =
            "SELECT jsonb_build_object('practice',practice_id,'version',practice_version_id,"
                    + "'item',item_id,'itemVersion',item_version,'developer',person_account_id,'outcome',outcome,"
                    + "'severity',severity,'recordedAt',recorded_at,'endedAt',ended_at,'endReason',end_reason,"
                    + "'evidenceVersion',evidence_version,'review',review_id)::text FROM result WHERE id=?";

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private PracticesPersonDataCatalog practices;

    @Autowired
    private ObjectMapper mapper;

    private Scenario scenario;
    private Scenario otherDeveloper;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        var developer = data.member(Objects.requireNonNull(scenario.workspace().getId()));
        otherDeveloper = new Scenario(
                scenario.workspace(),
                developer,
                scenario.practice(),
                data.onOtherWork(scenario).item());
    }

    @Test
    void shouldClearTheTextOfConvertedResultsInTheWorkspacesOfTheErasedPerson() {
        var converted = converted(otherDeveloper);
        UUID mark =
                data.mark(converted, ResultMarkKind.INCORRECT, developerId()).getId();
        jdbc.update(
                "UPDATE result_mark SET removed_at=created_at+interval '1 minute',"
                        + "removal_reason='The reviewer withdrew the mark.' WHERE id=?",
                mark);
        String facts = facts(converted);
        List<@Nullable String> problemFacts = problemFacts(converted);

        erase(person());

        assertThat(facts(converted)).as("the converted result keeps its facts").isEqualTo(facts);
        assertThat(jdbc.queryForMap(
                        "SELECT summary,explanation,evidence::text,example::text,coverage::text FROM result WHERE id=?",
                        converted.getId()))
                .containsEntry("summary", PracticesPersonDataCatalog.ERASED_TEXT)
                .containsEntry("explanation", null)
                .containsEntry("evidence", null)
                .containsEntry("example", null)
                .containsEntry("coverage", null);
        assertThat(problemFacts(converted)).as("its problems keep their facts").isEqualTo(problemFacts);
        assertThat(jdbc.queryForList(
                        "SELECT jsonb_build_object('summary',summary,'explanation',explanation,'citations',citations,"
                                + "'basis',basis,'nextStep',next_step)::text FROM problem WHERE result_id=?",
                        String.class,
                        converted.getId()))
                .singleElement()
                .satisfies(problem -> assertThat(mapper.readTree(problem))
                        .isEqualTo(mapper.readTree("{\"summary\":\"" + PracticesPersonDataCatalog.ERASED_TEXT
                                + "\",\"explanation\":\"\",\"citations\":[],\"basis\":null,\"nextStep\":null}")));
        assertThat(jdbc.queryForMap("SELECT reason,removal_reason,kind FROM result_mark WHERE id=?", mark))
                .containsEntry("reason", PracticesPersonDataCatalog.ERASED_TEXT)
                .containsEntry("removal_reason", PracticesPersonDataCatalog.ERASED_TEXT)
                .containsEntry("kind", "INCORRECT");
    }

    @Test
    void shouldKeepAConvertedResultInAWorkspaceWhereTheErasedPersonWasNeverActive() {
        var elsewhere = data.scenario();
        var converted = converted(elsewhere);

        erase(person());

        assertThat(summary(converted)).isEqualTo(CONVERTED_SUMMARY);
        assertThat(jdbc.queryForObject("SELECT explanation FROM result WHERE id=?", String.class, converted.getId()))
                .isEqualTo(CONVERTED_EXPLANATION);
    }

    @Test
    void shouldClearAConvertedResultInAWorkspaceThatTheErasedPersonLeft() {
        var left = data.scenario();
        var converted = converted(left);
        jdbc.update(
                "INSERT INTO membership(workspace_id,account_id,joined_at,left_at)"
                        + " VALUES (?,?,CURRENT_TIMESTAMP-interval '1 day',CURRENT_TIMESTAMP)",
                left.workspace().getId(),
                scenario.account().getId());

        erase(person());

        assertThat(summary(converted)).isEqualTo(PracticesPersonDataCatalog.ERASED_TEXT);
    }

    @Test
    void shouldKeepTheTextOfAResultOfTheCurrentModelThatHasNoCopyOfThePerson() {
        var current = data.result(otherDeveloper, ResultOutcome.NOT_MET, Instant.now());

        erase(person());

        assertThat(summary(current)).isEqualTo("Recorded result");
        assertThat(jdbc.queryForObject("SELECT summary FROM problem WHERE result_id=?", String.class, current.getId()))
                .isEqualTo("A recorded problem");
    }

    @Test
    void shouldDeleteTheErasedPersonsOwnConvertedResult() {
        var own = converted(scenario);

        erase(person());

        assertThat(count("SELECT count(*) FROM result WHERE id=?", own.getId())).isZero();
    }

    /**
     * Converted feedback goes with its copies through the feedback copy store: its comment on the work is in the
     * erasure report for an administrator to delete.
     */
    @Test
    void shouldDeleteConvertedFeedbackWithItsCopiesAndListItsCommentOnTheWork() {
        var converted = converted(otherDeveloper);
        UUID feedback = convertedFeedback(converted);
        UUID copy = postedCopy(feedback, converted.getWorkspaceId());
        var person = person();
        var frozen = select(person);

        assertThat(practices.contributors().stream()
                        .filter(store -> store.store().equals("feedback_copy"))
                        .findFirst()
                        .orElseThrow()
                        .externalDeliveries(Objects.requireNonNull(frozen.get("feedback_copy"))))
                .containsExactly(
                        new PersonDataContributor.ExternalDelivery(converted.getWorkspaceId(), POSTED_COMMENT));

        eraseInOrder(frozen, person);

        assertThat(count("SELECT count(*) FROM feedback WHERE id=?", feedback)).isZero();
        assertThat(count("SELECT count(*) FROM feedback_copy WHERE id=?", copy)).isZero();
        assertThat(count("SELECT count(*) FROM result WHERE id=?", converted.getId()))
                .as("the converted result stays, without its text")
                .isOne();
    }

    @Test
    void shouldExportNoTextOfAnotherDevelopersConvertedResultOrFeedback() {
        var converted = converted(otherDeveloper);
        UUID feedback = convertedFeedback(converted);

        var exported = export(person());

        assertThat(exported.get("converted_result_text")).singleElement().satisfies(row -> {
            assertThat(row.propertyNames()).containsExactlyInAnyOrder("id", "workspace_id");
            assertThat(row.path("id").asString()).isEqualTo(converted.getId().toString());
        });
        assertThat(exported.get("feedback"))
                .filteredOn(row -> row.path("id").asString().equals(feedback.toString()))
                .singleElement()
                .satisfies(row -> assertThat(row.propertyNames()).containsExactlyInAnyOrder("id", "workspace_id"));
        assertThat(exported.toString())
                .doesNotContain(CONVERTED_SUMMARY)
                .doesNotContain(CONVERTED_EXPLANATION)
                .doesNotContain(CONVERTED_FEEDBACK);
    }

    @Test
    void shouldChangeNothingWhenThePersonIsErasedAgain() {
        var converted = converted(otherDeveloper);
        data.mark(converted, ResultMarkKind.INCORRECT, developerId());
        erase(person());
        String result = row("result", "id", converted.getId());
        String problems = row("problem", "result_id", converted.getId());
        String marks = row("result_mark", "result_id", converted.getId());

        var again = select(person());
        assertThat(Objects.requireNonNull(again.get("converted_result_text")).rows())
                .as("a cleared result holds no text to select")
                .isEmpty();
        eraseInOrder(again, person());

        assertThat(row("result", "id", converted.getId())).isEqualTo(result);
        assertThat(row("problem", "result_id", converted.getId())).isEqualTo(problems);
        assertThat(row("result_mark", "result_id", converted.getId())).isEqualTo(marks);
    }

    /** A converted result whose source kinds the upgrade could not record stays withheld without its evidence. */
    @Test
    void shouldKeepAConvertedResultWithheldWhenItsSourceKindsAreNotRecorded() {
        var converted = converted(otherDeveloper);
        asOwnerOfHistory(() -> jdbc.update("UPDATE result SET source_kinds=NULL WHERE id=?", converted.getId()));

        erase(person());

        String evidence = Objects.requireNonNull(
                jdbc.queryForObject("SELECT evidence::text FROM result WHERE id=?", String.class, converted.getId()));
        assertThat(evidence).doesNotContain(CONVERTED_SUMMARY);
        assertThat(Result.sourceKinds(mapper.readTree(evidence), null)).isNull();
    }

    @Test
    void shouldAdmitOnlyTheRedactionOfAConvertedResultsText() {
        var converted = converted(otherDeveloper);
        var met = converted(onOtherWork(), ResultOutcome.MET);
        var current = data.result(onOtherWork(), ResultOutcome.NOT_MET, Instant.now());
        String redaction = "UPDATE result SET summary='" + PracticesPersonDataCatalog.ERASED_TEXT
                + "',explanation=NULL,evidence=NULL,example=NULL,coverage=NULL";

        assertThatThrownBy(
                        () -> jdbc.update("UPDATE result SET summary='Another summary' WHERE id=?", converted.getId()))
                .as("another text")
                .hasMessageContaining("result facts are immutable");
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE result SET summary=NULL,explanation=NULL,evidence=NULL,example=NULL,coverage=NULL"
                                + " WHERE id=?",
                        met.getId()))
                .as("a summary removed instead of replaced")
                .hasMessageContaining("result facts are immutable");
        assertThatThrownBy(
                        () -> jdbc.update(redaction + ",item_version='another version' WHERE id=?", converted.getId()))
                .as("the redaction with a change of a fact")
                .hasMessageContaining("result facts are immutable");
        assertThatThrownBy(() -> jdbc.update(
                        redaction + ",ended_at=recorded_at,end_reason='REPLACED' WHERE id=?", converted.getId()))
                .as("the redaction with an end")
                .hasMessageContaining("result facts are immutable");
        assertThatThrownBy(() -> jdbc.update(redaction + " WHERE id=?", current.getId()))
                .as("the redaction of a result of the current model")
                .hasMessageContaining("result facts are immutable");

        assertThat(jdbc.update(redaction + " WHERE id=?", converted.getId())).isOne();
        assertThat(summary(converted))
                .as("ck_result_summary accepts the fixed text of a result that is not met")
                .isEqualTo(PracticesPersonDataCatalog.ERASED_TEXT);
        assertThat(summary(current)).isEqualTo("Recorded result");
    }

    /** A result of the scenario's developer that is not met, written as the 1.0 upgrade converted it, with a problem. */
    private Result converted(Scenario of) {
        return converted(of, ResultOutcome.NOT_MET);
    }

    private Result converted(Scenario of, ResultOutcome outcome) {
        var result = data.result(of, outcome, Instant.now().minus(Duration.ofHours(1)));
        asOwnerOfHistory(() -> jdbc.update(
                "UPDATE result SET evidence_version=0,summary=?,explanation=? WHERE id=?",
                CONVERTED_SUMMARY,
                CONVERTED_EXPLANATION,
                result.getId()));
        return result;
    }

    /** Feedback that the 1.0 upgrade converted, delivered on the work and resting on {@code result}. */
    private UUID convertedFeedback(Result result) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO feedback(id,workspace_id,review_id,item_id,person_account_id,destination,state,body,checks,"
                        + "created_at,delivered_at) VALUES(?,?,?,?,?,'ON_WORK','DELIVERED',?,"
                        + "CAST('{\"MIGRATION\":{\"deliveryState\":\"DELIVERED\"}}' AS jsonb),?,?)",
                id,
                result.getWorkspaceId(),
                result.getReviewId(),
                result.getItemId(),
                result.getDeveloperId(),
                CONVERTED_FEEDBACK,
                Timestamp.from(Instant.now()),
                Timestamp.from(Instant.now()));
        jdbc.update(
                "INSERT INTO feedback_basis(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)"
                        + " VALUES(?,?,?,?,?,0)",
                UUID.randomUUID(),
                result.getWorkspaceId(),
                id,
                result.getId(),
                result.getDeveloperId());
        return id;
    }

    /** The feedback's summary comment, posted on the work. */
    private UUID postedCopy(UUID feedback, long workspaceId) {
        UUID copy = FeedbackIds.copy(feedback, FeedbackCopyKind.SUMMARY, 0);
        jdbc.update(
                """
                INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,state,write_key,write_marker,
                    write_started_at,external_url,created_at,posted_at)
                VALUES (?,?,?,'SUMMARY',0,'POSTED',?,?,CURRENT_TIMESTAMP,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                """,
                copy,
                workspaceId,
                feedback,
                copy.toString(),
                FeedbackTestMarkers.copyMarker(copy),
                POSTED_COMMENT);
        return copy;
    }

    /** The other developer on new work: a developer has one current result for a practice and item. */
    private Scenario onOtherWork() {
        return new Scenario(
                otherDeveloper.workspace(),
                otherDeveloper.account(),
                otherDeveloper.practice(),
                data.onOtherWork(otherDeveloper).item());
    }

    private long developerId() {
        return Objects.requireNonNull(otherDeveloper.account().getId());
    }

    /** The erased person: the scenario's developer, a member of its workspace, as the resolver finds their account. */
    private PersonScope person() {
        return new PersonScope(scenario.account().getId(), List.of(), List.of());
    }

    private String facts(Result result) {
        return Objects.requireNonNull(jdbc.queryForObject(FACTS, String.class, result.getId()));
    }

    private List<@Nullable String> problemFacts(Result result) {
        return jdbc.queryForList(
                "SELECT jsonb_build_object('id',id,'position',position,'key',key,'severity',severity)::text"
                        + " FROM problem WHERE result_id=? ORDER BY position",
                String.class,
                result.getId());
    }

    private String summary(Result result) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT summary FROM result WHERE id=?", String.class, result.getId()));
    }

    private String row(String table, String column, UUID id) {
        return String.join(
                "\n",
                jdbc.queryForList(
                        "SELECT to_jsonb(t)::text FROM " + table + " t WHERE " + column
                                + "=? ORDER BY to_jsonb(t)::text",
                        String.class,
                        id));
    }

    /** Writes rows that only the 1.0 upgrade writes, past the triggers that guard them. */
    private void asOwnerOfHistory(Runnable write) {
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            write.run();
        });
    }

    /** What a person export holds for each store. */
    private Map<String, List<JsonNode>> export(PersonScope person) {
        return practices.contributors().stream()
                .collect(Collectors.toMap(
                        PersonDataContributor::store,
                        store -> Objects.requireNonNull(
                                transactions.execute(status -> store.export(store.select(person), person)))));
    }

    private void erase(PersonScope person) {
        eraseInOrder(select(person), person);
    }

    private Map<String, PersonDataSelection> select(PersonScope person) {
        return practices.contributors().stream()
                .collect(Collectors.toMap(PersonDataContributor::store, store -> store.select(person)));
    }

    /** Erases each store in its order and in its own transaction, as the request's steps do. */
    private void eraseInOrder(Map<String, PersonDataSelection> frozen, PersonScope person) {
        practices.contributors().stream()
                .sorted(Comparator.comparingInt(PersonDataContributor::getOrder))
                .forEach(store -> transactions.execute(
                        status -> store.erase(Objects.requireNonNull(frozen.get(store.store())), person)));
    }

    private long count(String sql, Object argument) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, argument));
    }
}
