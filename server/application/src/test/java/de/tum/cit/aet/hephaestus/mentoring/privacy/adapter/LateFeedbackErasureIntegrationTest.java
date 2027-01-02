package de.tum.cit.aet.hephaestus.mentoring.privacy.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.PlannedWords;
import de.tum.cit.aet.hephaestus.platform.privacy.TestDataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Feedback composed after a person's erasure was admitted, from a check that the erasure froze, is not in the frozen
 * feedback selection (#5350). The check step deletes it with the check when it stayed in Hephaestus, and refuses when
 * a copy of it may be outside.
 */
class LateFeedbackErasureIntegrationTest extends BaseIntegrationTest {
    private static final String BODY = "late-feedback-canary";

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private PracticesPersonDataCatalog practices;

    @Autowired
    private OwnerScope owners;

    private Scenario scenario;
    private PersonScope person;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario(DefinitionTestFixtures.definition());
        person = new PersonScope(scenario.account().getId(), List.of(), List.of());
    }

    @Test
    void shouldDeleteFeedbackComposedAfterTheAdmissionFromAFrozenCheck() {
        UUID check = check();
        var frozen = preview();
        UUID late = feedback(check);
        copy(late, "PLANNED", null);

        var erased = eraseInOrder(frozen);

        assertThat(erased.get("review_check"))
                .as("the check step counts the check and the late feedback that it deleted with it")
                .isEqualTo(2L);
        assertThat(count("SELECT count(*) FROM review_check WHERE id=?", check)).isZero();
        assertThat(count("SELECT count(*) FROM feedback WHERE id=?", late)).isZero();
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject("SELECT count(*) FROM comment_placement WHERE owner_id=?", Long.class, late))
                .isZero();
        assertThat(count("SELECT count(*) FROM feedback_copy WHERE feedback_id=?", late))
                .isZero();
        assertThat(count("SELECT count(*) FROM feedback WHERE body=?", BODY))
                .as("no body of the late feedback remains")
                .isZero();
    }

    /** The entry is of somebody else, so the person's own step on the plan does not reach the problem. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldForgetTheWordsThatAPlanTookFromAnErasedResultAndKeepWhoWasTold(boolean accountBound) {
        UUID check = check();
        var told = PlannedWords.of(check);
        var kept = PlannedWords.of(data.check(
                        data.inAnotherWorkspace(scenario),
                        CheckOutcome.NOT_MET,
                        Instant.now().minus(Duration.ofHours(1)))
                .getId());
        var ofChecks = new PersonDataSelection(List.of(new PersonDataSelection.RowKey(Map.of(
                "id", check.toString(),
                "workspace_id", String.valueOf(scenario.workspace().getId())))));

        transactions.executeWithoutResult(status -> {
            owners.ofPerson(accountBound ? person.accountId() : null, person.identities());
            store("review_check").erase(ofChecks, person);
        });

        assertThat(count("SELECT count(*) FROM review_check WHERE id=?", check)).isZero();
        assertThat(told.forgotten()).isTrue();
        assertThat(kept.forgotten()).isFalse();
    }

    @Test
    void shouldRefuseTheCheckStepWhenACopyOfTheLateFeedbackMayBeOutsideHephaestus() {
        UUID check = check();
        var frozen = preview();
        UUID late = feedback(check);
        copy(late, "WRITE_STARTED", Instant.now());

        assertThatThrownBy(() -> eraseInOrder(frozen))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("outside Hephaestus");

        assertThat(count("SELECT count(*) FROM review_check WHERE id=?", check))
                .as("the check step rolled back")
                .isOne();
        assertThat(count("SELECT count(*) FROM feedback_copy WHERE feedback_id=?", late))
                .as("the copy keeps its locator for its removal")
                .isOne();
    }

    /**
     * #5258: Resume merges each store's frozen selection with what the scope selects now. The feedback copy step then
     * names the late copy, so the administrator is asked to remove it, the step deletes it, and the check step passes.
     */
    @Test
    void shouldEraseTheLateFeedbackAndListItsCopyWhenTheResumedSelectionNamesThem() {
        UUID check = check();
        var frozen = preview();
        UUID late = feedback(check);
        UUID copy = copy(late, "WRITE_STARTED", Instant.now());
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET state='POSTED', external_ref='late-ref', posted_at=now() WHERE copy_id=?",
                        copy);
        assertThatThrownBy(() -> eraseInOrder(frozen)).isInstanceOf(IllegalStateException.class);

        var resumed = resume(frozen);

        assertThat(store("feedback_copy").externalDeliveries(Objects.requireNonNull(resumed.get("feedback_copy"))))
                .as("the administrator is asked to remove the late copy")
                .extracting(ExternalDelivery::locator)
                .contains("late-ref");
        eraseInOrder(resumed);
        assertThat(count("SELECT count(*) FROM review_check WHERE id=?", check)).isZero();
        assertThat(count("SELECT count(*) FROM feedback WHERE id=?", late)).isZero();
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject("SELECT count(*) FROM comment_placement WHERE owner_id=?", Long.class, late))
                .isZero();
        assertThat(count("SELECT count(*) FROM feedback_copy WHERE id=?", copy)).isZero();
    }

    private UUID check() {
        return data.check(scenario, CheckOutcome.NOT_MET, Instant.now().minus(Duration.ofHours(1)))
                .getId();
    }

    /** Feedback that cites the check, inserted after the preview as a composer would. */
    private UUID feedback(UUID checkId) {
        UUID id = UUID.randomUUID();
        var check =
                jdbc.queryForMap("SELECT review_id, item_id, about_account_id FROM review_check WHERE id = ?", checkId);
        jdbc.update(
                "INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,"
                        + "created_at) VALUES(?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,'PRACTICE_PAGE','READY',?,?)",
                id,
                scenario.workspace().getId(),
                check.get("review_id"),
                check.get("item_id"),
                check.get("item_id"),
                scenario.workspace().getId(),
                check.get("about_account_id"),
                BODY,
                Timestamp.from(Instant.now()));
        jdbc.update(
                "INSERT INTO text_source(id,workspace_id,feedback_id,check_id,person_account_id,ordinal)"
                        + " VALUES(?,?,?,?,?,0)",
                UUID.randomUUID(),
                scenario.workspace().getId(),
                id,
                checkId,
                check.get("about_account_id"));
        return id;
    }

    private UUID copy(UUID feedback, String state, @Nullable Instant writeStartedAt) {
        UUID id = UUID.randomUUID();
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        """
                WITH sample (id,workspace_id,feedback_id,kind,position,state,write_started_at) AS (
                 VALUES (CAST(? AS uuid),?,CAST(? AS uuid),'SUMMARY',0,?,CAST(? AS timestamptz))
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position)
                 SELECT id,workspace_id,feedback_id,kind,position FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,write_started_at)
                SELECT id,workspace_id,feedback_id,'PRESENT',CASE state WHEN 'POSTED' THEN 'PRESENT' WHEN 'RETRACTED' THEN 'GONE' WHEN 'WRITE_STARTED' THEN 'UNKNOWN' ELSE 'NOTHING' END,
                       state,write_started_at FROM sample JOIN stored USING(id)
                """,
                        id,
                        scenario.workspace().getId(),
                        feedback,
                        state,
                        writeStartedAt == null ? null : Timestamp.from(writeStartedAt));
        return id;
    }

    /** Freezes each store's selection, as the request's admission does. */
    private Map<String, PersonDataSelection> preview() {
        return Objects.requireNonNull(transactions.execute(status -> {
            bindPerson();
            return practices.contributors().stream()
                    .collect(Collectors.toMap(PersonDataContributor::store, store -> store.select(person)));
        }));
    }

    /** Each store's frozen rows and the rows the scope selects now, as Resume merges them. */
    private Map<String, PersonDataSelection> resume(Map<String, PersonDataSelection> frozen) {
        var now = preview();
        return practices.contributors().stream()
                .collect(Collectors.toMap(
                        PersonDataContributor::store,
                        store -> new PersonDataSelection(List.copyOf(new LinkedHashSet<>(Stream.concat(
                                        Objects.requireNonNull(frozen.get(store.store())).rows().stream(),
                                        Objects.requireNonNull(now.get(store.store())).rows().stream())
                                .toList())))));
    }

    private PersonDataContributor store(String name) {
        return practices.contributors().stream()
                .filter(store -> store.store().equals(name))
                .findFirst()
                .orElseThrow();
    }

    /**
     * Erases each store in its order and in its own transaction, as the request's steps do. Returns each store's count.
     */
    private Map<String, Long> eraseInOrder(Map<String, PersonDataSelection> frozen) {
        Map<String, Long> erased = new HashMap<>();
        practices.contributors().stream()
                .sorted(Comparator.comparingInt(store -> TestDataOwner.position(store.store())))
                .forEach(store -> erased.put(store.store(), Objects.requireNonNull(transactions.execute(status -> {
                    bindPerson();
                    return store.erase(Objects.requireNonNull(frozen.get(store.store())), person);
                }))));
        return erased;
    }

    /** As the request binds the person in each of its transactions. */
    private void bindPerson() {
        owners.ofPerson(person.accountId(), person.identities());
    }

    private long count(String sql, Object argument) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, argument));
    }
}
