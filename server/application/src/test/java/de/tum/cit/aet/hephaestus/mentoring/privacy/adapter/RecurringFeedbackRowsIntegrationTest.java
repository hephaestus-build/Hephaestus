package de.tum.cit.aet.hephaestus.mentoring.privacy.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.context.evidence.Looked;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.RecurringFeedbackRows;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.RecurringFeedbackRows.OnPage;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.RecurringFeedbackRows.RecurringFeedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.CurrentResponse;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.RecurringFeedbackTexts;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.reviews.privacy.spi.FeedbackErasure;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.CriterionRows;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Recurring feedback stays with its sources, its person and its workspace. */
@OwnerScope.StoredOwnerOperation
class RecurringFeedbackRowsIntegrationTest extends BaseIntegrationTest {
    private static final Instant AT = Instant.now().minus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MILLIS);

    @Autowired
    private PersonDataRows operations;

    @Autowired
    private RecurringFeedbackRows rows;

    @Autowired
    private RecurringFeedbackTexts texts;

    @Autowired
    private FeedbackResponseRepository responses;

    @Autowired
    private RecurringFeedbackPersonData person;

    @Autowired
    private FeedbackErasure erasure;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixture;

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();
    private Scenario scenario;
    private long workspace;
    private long account;
    private long criterion;

    @BeforeEach
    void setUp() {
        scenario = data.scenario();
        workspace = scenario.workspace().getId();
        account = Objects.requireNonNull(scenario.account().getId());
        criterion = CriterionRows.add(workspace);
    }

    @Test
    void shouldKeepTheWholeFeedbackAndTheFirstTimeThatThePersonReadIt() {
        var one = check(workspace);
        var other = check(workspace);
        var first = add(feedback(AT, null, Set.of(one, other)));
        assertThat(rows.current(workspace, account)).containsExactly(first);

        rows.read(workspace, account, List.of(first.id()), AT.plusSeconds(60));
        rows.read(workspace, account, List.of(first.id()), AT.plusSeconds(120));
        assertThat(rows.current(workspace, account))
                .singleElement()
                .extracting(RecurringFeedback::readAt)
                .isEqualTo(AT.plusSeconds(60));
    }

    @Test
    void shouldShowOnlyTheNewerOfTwoAndLetOneReplaceItOnce() {
        var first = add(feedback(AT, null, Set.of(check(workspace))));
        var second = add(feedback(AT.plusSeconds(1), first.id(), Set.of(check(workspace))));
        assertThat(rows.current(workspace, account)).containsExactly(second);
        assertThatThrownBy(() -> add(feedback(AT.plusSeconds(2), first.id(), Set.of(check(workspace)))))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("uk_recurring_feedback_replaces");
    }

    @Test
    void shouldKeepReplacedFeedbackOnlyForAMarkFromBeforeTheNewerOne() {
        var marked = add(feedback(AT, null, Set.of(check(workspace))));
        answer(marked, "ADDRESSED", AT.plusSeconds(1));
        var late = add(feedback(AT.plusSeconds(2), marked.id(), Set.of(check(workspace))));
        // A cleared answer is no mark, and neither is an answer from after the newer feedback.
        answer(late, null, AT.plusSeconds(3));
        var newest = add(feedback(AT.plusSeconds(4), late.id(), Set.of(check(workspace))));
        answer(late, "ADDRESSED", AT.plusSeconds(5));

        assertThat(rows.onPage(workspace, account, List.of()))
                .containsExactly(new OnPage(newest, null, true), new OnPage(marked, late.preparedAt(), true));
        // A comment on the work about the same answer keeps the other one too.
        assertThat(rows.onPage(workspace, account, late.checks()))
                .containsExactly(
                        new OnPage(newest, null, true),
                        new OnPage(late, newest.preparedAt(), false),
                        new OnPage(marked, late.preparedAt(), true));

        answer(marked, null, AT.plusSeconds(6));
        assertThat(inWorkspace(() -> responses.findCurrentOnPage(workspace, List.of(marked.id(), late.id()))))
                .extracting(CurrentResponse::target, CurrentResponse::resolution)
                .containsExactlyInAnyOrder(tuple(marked.id(), null), tuple(late.id(), "ADDRESSED"));
        assertThat(inWorkspace(() -> responses.findAtReplacement(workspace, List.of(marked.id(), late.id()))))
                .extracting(CurrentResponse::target, CurrentResponse::resolution)
                .containsExactlyInAnyOrder(tuple(marked.id(), "ADDRESSED"), tuple(late.id(), null));
    }

    private void answer(RecurringFeedback feedback, @Nullable String resolution, Instant at) {
        owner.update("""
                INSERT INTO feedback_response(id,workspace_id,account_id,recurring_feedback_id,resolution,created_at)
                VALUES (?,?,?,?,?,?)
                """, UUID.randomUUID(), workspace, account, feedback.id(), resolution, Timestamp.from(at));
    }

    private <T> T inWorkspace(Supplier<T> read) {
        return Objects.requireNonNull(transactions.execute(_ -> {
            owners.keepWorkspaceJob(workspace);
            return read.get();
        }));
    }

    @Test
    void shouldGoWithTheFirstOfItsSources() {
        var gone = check(workspace);
        var kept = check(workspace);
        add(feedback(AT, null, Set.of(gone, kept)));
        var other = add(feedback(AT.plusSeconds(1), null, Set.of(kept)));

        inWorkspace(() -> fixture.update("DELETE FROM reviews.review_check WHERE id=?", gone));

        assertThat(rows.current(workspace, account)).containsExactly(other);
        assertThat(owner.queryForObject("SELECT count(*) FROM reviews.review_check WHERE id=?", Long.class, kept))
                .isOne();
    }

    @Test
    void shouldStayInItsWorkspaceAndWithItsPerson() {
        var feedback = add(feedback(AT, null, Set.of(check(workspace))));
        var elsewhere = data.scenario();
        long foreign = elsewhere.workspace().getId();
        assertThat(rows.current(foreign, account)).isEmpty();
        assertThat(rows.current(
                        workspace, Objects.requireNonNull(elsewhere.account().getId())))
                .isEmpty();
        rows.read(foreign, account, List.of(feedback.id()), AT);
        assertThat(rows.current(workspace, account)).containsExactly(feedback);
        var foreignCheck = check(foreign);
        assertThatThrownBy(() -> add(feedback(AT, null, Set.of(foreignCheck))))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("fk_recurring_feedback_basis_check");
    }

    @Test
    void shouldGiveThePersonTheirFeedbackWithoutWordsWhileASourceIsBeingErased() {
        var held = check(workspace);
        add(feedback(AT, null, Set.of(check(workspace))));
        add(feedback(AT.plusSeconds(1), null, Set.of(held)));
        var request = UUID.randomUUID();
        owner.update("""
                INSERT INTO person_data_request(organization_id,id,state,created_at,expires_at,version,counts_json,
                    completed_json,selections_json)
                VALUES ((SELECT organization_id FROM workspace WHERE id=?),?,'ERASING',now(),now()+interval '1 day',0,'{}','{}',
                    jsonb_build_object('review_check',jsonb_build_object('rows',jsonb_build_array(
                        jsonb_build_object('columns',jsonb_build_object('id',CAST(? AS text))))))::text)
                """, workspace, request, held);
        try {
            var file = exported(account);
            assertThat(file).hasSize(2);
            assertThat(file.path(0).path("headline").asString()).isEqualTo("The description leaves out the reason");
            assertThat(file.path(0).path("nextStep").asString()).isEqualTo("Write the reason first.");
            assertThat(file.path(1).path("erasurePending").asBoolean()).isTrue();
            assertThat(file.path(1).toString()).doesNotContain("description", "reason");
            var records = records(account);
            assertThat(records)
                    .extracting(row -> row.has("headline"), row -> row.has("text"), row -> row.has("next_step"))
                    .as("the records beside the named fields leave out the same words")
                    .containsExactlyInAnyOrder(tuple(true, true, true), tuple(false, false, false));
        } finally {
            owner.update("DELETE FROM person_data_request WHERE id=?", request);
        }
        assertThat(exported(Objects.requireNonNull(data.member(workspace).getId())))
                .isEmpty();
    }

    @Test
    void shouldGoWithThePersonAndWithTheWordsOfAnErasedOne() {
        add(feedback(AT, null, Set.of(check(workspace))));
        var request = new TextErasure.Request(UUID.randomUUID(), workspace, new PersonScope(4L, List.of(), List.of()));
        assertThat(person.replace(request, words -> words)).isZero();
        assertThat(person.replace(request, words -> words.replace("reason", "[erased]")))
                .isOne();
        assertThat(rows.current(workspace, account)).isEmpty();

        add(feedback(AT, null, Set.of(check(workspace))));
        transactions.executeWithoutResult(_ -> {
            owners.ofJob(account);
            person.eraseAccount(account);
        });
        assertThat(rows.current(workspace, account)).isEmpty();
    }

    @Test
    void shouldLeaveWithTheHistoryAndWithTheWorkspace() {
        add(feedback(AT, null, Set.of(check(workspace))));
        var kept = add(feedback(AT.plusSeconds(1), null, Set.of(check(workspace))));
        assertThat(erasure.workspacesWithExpiredRecords(AT.minusSeconds(1))).doesNotContain(workspace);
        assertThat(erasure.workspacesWithExpiredRecords(AT)).contains(workspace);
        erasure.deleteExpiredRecords(workspace, AT);
        assertThat(rows.current(workspace, account)).containsExactly(kept);

        transactions.executeWithoutResult(_ -> erasure.deleteWorkspaceFeedback(workspace));
        assertThat(rows.current(workspace, account)).isEmpty();
    }

    private List<JsonNode> records(long reader) {
        var store = person.contributors().getFirst();
        var scope = new PersonScope(reader, List.of(), List.of());
        return Objects.requireNonNull(transactions.execute(_ -> {
            owners.ofJob(reader);
            return operations.export(store, operations.select(store, scope), scope);
        }));
    }

    private JsonNode exported(long reader) {
        return Objects.requireNonNull(transactions.execute(_ -> {
            owners.ofJob(reader);
            return person.sections(reader, mapper).getFirst().value();
        }));
    }

    @Test
    void shouldGoWhenItsWriterLookedAtErasedWorkOrNobodyCanSay() {
        var kept = add(feedback(AT, null, Set.of(check(workspace))), Set.of("12"));
        add(feedback(AT.plusSeconds(1), null, Set.of(check(workspace))), Set.of("12", "34"));
        add(feedback(AT.plusSeconds(2), null, Set.of(check(workspace))), Set.of(Looked.unknown(workspace)));
        texts.forget(data.scenario().workspace().getId(), Set.of("12"));
        assertThat(rows.current(workspace, account)).hasSize(3);

        texts.forget(workspace, Set.of("34"));
        assertThat(rows.current(workspace, account)).containsExactly(kept);
    }

    private RecurringFeedback add(RecurringFeedback feedback) {
        return add(feedback, Set.of());
    }

    private RecurringFeedback add(RecurringFeedback feedback, Set<String> looked) {
        transactions.executeWithoutResult(_ -> rows.add(feedback, looked));
        return feedback;
    }

    private RecurringFeedback feedback(Instant at, @Nullable UUID replaces, Set<UUID> checks) {
        return new RecurringFeedback(
                UUID.randomUUID(),
                workspace,
                account,
                criterion,
                "The description leaves out the reason",
                "Two pull requests say what changes and not the reason.",
                "Write the reason first.",
                at,
                null,
                replaces,
                checks);
    }

    /** An answer alone. What it says and where it comes from do not matter here. */
    private UUID check(long ws) {
        var id = UUID.randomUUID();
        transactions.executeWithoutResult(_ -> {
            owners.keepWorkspaceJob(ws);
            fixture.execute("SET LOCAL session_replication_role = replica");
            new SchemaRowSeeder(fixture)
                    .insert(
                            "reviews.review_check",
                            Map.of(
                                    "id",
                                    id,
                                    "workspace_id",
                                    ws,
                                    "status",
                                    "NOT_APPLICABLE",
                                    "answer_form",
                                    "DECISION",
                                    // One item has one answer in force for a criterion.
                                    "item_id",
                                    ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE)));
        });
        return id;
    }
}
