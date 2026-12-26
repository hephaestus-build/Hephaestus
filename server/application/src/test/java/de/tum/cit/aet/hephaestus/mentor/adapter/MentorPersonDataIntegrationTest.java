package de.tum.cit.aet.hephaestus.mentor.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataReceiptCounts;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.ArrayList;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * What a person-data request lists and erases of the mentor's rows (ADR 0158): the person's own rows, and the questions
 * that the person asked a project team, which the person's binding cannot read. Each attempt comes with what it read, a
 * basis and its edges. A team's sealed review, its request, and that request's attempt and basis name no person and
 * stay. Each test is one row of the case table in the pull request.
 */
class MentorPersonDataIntegrationTest extends BaseIntegrationTest {
    private static final List<String> STORES = List.of(
            "mentor_event",
            "mentor_attempt_basis_edge",
            "mentor_attempt_basis",
            "mentor_attempt",
            "mentor_request",
            "mentor_source",
            "mentor_owner");

    /** The stores of a question that a member asked a team. A team has no message events. */
    private static final List<String> TEAM_QUESTION_STORES = List.of(
            "mentor_attempt_basis_edge", "mentor_attempt_basis", "mentor_attempt", "mentor_request", "mentor_source");

    /** The stores of a sealed review: its event, its request, and the request's attempt with its basis. */
    private static final List<String> REVIEW_STORES = List.of(
            "mentor_event", "mentor_attempt_basis_edge", "mentor_attempt_basis", "mentor_attempt", "mentor_request");

    @Autowired
    private MentorPersonDataCatalog catalog;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MentorWorkspaceCleanup cleanup;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcTemplate jdbc;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private long student;
    private long classmate;
    private long workspace;
    private UUID team;

    @BeforeEach
    void setUp() {
        student = account();
        classmate = account();
        workspace = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("mentor-data-" + UUID.randomUUID()))
                .getId());
        team = UUID.randomUUID();
        owner.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                team,
                workspace);
    }

    @Test
    void shouldListAndEraseThePersonsOwnRowsOfEveryStore() {
        Question own = personalQuestion(student);
        orderingRow(student);

        for (String store : STORES) {
            assertThat(keys(select(store, student))).as(store).containsExactly(own.get(store));
            assertThat(erase(store, student)).as(store).isOne();
        }

        for (String store : STORES)
            assertThat(count(store, own.get(store))).as(store).isZero();
    }

    /**
     * The export of the person's own rows holds every column but three: the account, which is the person, an attempt's
     * lease token and the native IDs of its readers. An ordering row's account is its key, so it stays.
     */
    @Test
    void shouldExportEveryColumnOfThePersonsOwnRowsButTheAccountTheLeaseTokenAndTheReaders() {
        Question own = personalQuestion(student);
        orderingRow(student);

        for (String store : STORES) {
            var contributor = store(store);
            var records = as(
                    student,
                    () -> PersonDataBundles.records(contributor, contributor.select(scope(student)), scope(student)));
            var exported = new ArrayList<>(owner.queryForList(
                    "SELECT column_name FROM information_schema.columns WHERE table_schema = 'public'"
                            + " AND table_name = ?",
                    String.class,
                    store));
            exported.removeAll(List.of("lease_token", "observed_readers"));
            if (!"mentor_owner".equals(store)) exported.remove("account_id");

            assertThat(records).as(store).singleElement().satisfies(record -> {
                var columns = Set.copyOf(record.propertyNames());
                assertThat(record.path(keyColumn(columns)).asString()).isEqualTo(own.get(store));
                assertThat(columns).containsExactlyInAnyOrderElementsOf(exported);
            });
        }
    }

    /**
     * The export of the person's reply coverage holds every column of the table but the account, which is the person,
     * and the erasure removes the whole row. A column that the schema adds or drops without the store fails this test.
     */
    @Test
    void shouldExportEveryColumnOfThePersonsReplyCoverageButTheAccountAndEraseItsRow() {
        Question own = personalQuestion(student);
        String sourceKey = "slack:v1:" + "c".repeat(40);
        owner.update("""
                INSERT INTO reply_coverage(workspace_id, source_key, account_id, request_id, delivery_key)
                VALUES (?, ?, ?, ?, ?)
                """, workspace, sourceKey, student, own.request(), "slack:v1:" + "d".repeat(40));
        var contributor = store("reply_coverage");
        var records = as(
                student,
                () -> PersonDataBundles.records(contributor, contributor.select(scope(student)), scope(student)));
        var columns = new ArrayList<>(owner.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_schema = 'public'"
                        + " AND table_name = 'reply_coverage'",
                String.class));
        columns.remove("account_id");

        assertThat(records).singleElement().satisfies(record -> {
            assertThat(record.path("source_key").asString()).isEqualTo(sourceKey);
            assertThat(Set.copyOf(record.propertyNames())).containsExactlyInAnyOrderElementsOf(columns);
        });
        assertThat(erase("reply_coverage", student)).isOne();
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM reply_coverage WHERE workspace_id = ? AND source_key = ?",
                        Integer.class,
                        workspace,
                        sourceKey))
                .isZero();
    }

    /** The owner functions reach a member's team rows only for the account that the job binds. */
    @Test
    void shouldRefuseTheOwnerFunctionsForAnotherAccountOrWithoutABinding() {
        Question asked = teamQuestion(student);
        String rows = "SELECT count(*) FROM public.mentor_member_rows(?, 'mentor_source')";
        String erase = "SELECT public.mentor_erase_member(?, 'mentor_source')";

        for (String sql : List.of(rows, erase)) {
            assertThatThrownBy(() -> as(classmate, () -> call(sql, student)))
                    .as("another account's binding")
                    .rootCause()
                    .hasMessageContaining("binds another account");
            assertThatThrownBy(() -> inTransaction(() -> call(sql, student)))
                    .as("no binding")
                    .rootCause()
                    .hasMessageContaining("binds another account");
        }
        assertThat(as(student, () -> call(rows, student)))
                .as("the person's own binding")
                .isOne();
        assertThat(count("mentor_source", asked.get("mentor_source"))).isOne();
    }

    @Test
    void shouldListAndEraseTheQuestionsThePersonAskedATeamAndNoOtherMembers() {
        Question asked = teamQuestion(student);
        Question colleagues = teamQuestion(classmate);

        for (String store : TEAM_QUESTION_STORES) {
            assertThat(keys(select(store, student))).as(store).containsExactly(asked.get(store));
            assertThat(erase(store, student)).as(store).isOne();
        }

        for (String store : TEAM_QUESTION_STORES) {
            assertThat(count(store, asked.get(store)))
                    .as("the person's " + store)
                    .isZero();
            assertThat(count(store, colleagues.get(store)))
                    .as("another member's " + store)
                    .isOne();
        }
    }

    @Test
    void shouldExportTheTeamQuestionsOfOnlyThePerson() {
        Question asked = teamQuestion(student);
        teamQuestion(classmate);
        var store = store("mentor_source");
        var selection = as(student, () -> store.select(scope(student)));

        var records = as(student, () -> PersonDataBundles.records(store, selection, scope(student)));

        assertThat(records).singleElement().satisfies(record -> {
            assertThat(record.path("id").asString()).isEqualTo(asked.get("mentor_source"));
            assertThat(record.path("owner_kind").asString()).isEqualTo("TEAM");
            assertThat(record.path("team_id").asString()).isEqualTo(team.toString());
            assertThat(record.has("account_id")).isFalse();
        });
        var edges = store("mentor_attempt_basis_edge");
        var edgeSelection = as(student, () -> edges.select(scope(student)));
        assertThat(as(student, () -> PersonDataBundles.records(edges, edgeSelection, scope(student))))
                .singleElement()
                .satisfies(record -> {
                    assertThat(record.path("attempt_id").asString()).isEqualTo(asked.get("mentor_attempt"));
                    assertThat(record.path("ordinal").asInt()).isZero();
                    assertThat(record.path("ref_id").asString()).isEqualTo("message-" + asked.get("mentor_attempt"));
                    assertThat(record.has("account_id")).isFalse();
                });
    }

    @Test
    void shouldKeepATeamsSealedReviewItsRequestAndItsAttemptWhenAMemberIsErasedOrSlackIsDisconnected() {
        Review review = teamReview();
        Question asked = teamQuestion(student);

        for (String store : STORES) {
            assertThat(keys(select(store, student))).as(store).doesNotContain(review.get(store));
            erase(store, student);
        }
        new TransactionTemplate(transactions).executeWithoutResult(status -> cleanup.eraseSlackRows(workspace));

        assertThat(count("mentor_source", asked.get("mentor_source"))).isZero();
        for (String store : REVIEW_STORES)
            assertThat(count(store, review.get(store)))
                    .as("the team's " + store)
                    .isOne();
    }

    @Test
    void shouldEraseThePersonsOwnSealedReviewAndItsRequest() {
        Review review = personalReview(student);

        for (String store : REVIEW_STORES) {
            assertThat(keys(select(store, student))).as(store).containsExactly(review.get(store));
            assertThat(erase(store, student)).as(store).isOne();
        }

        for (String store : REVIEW_STORES)
            assertThat(count(store, review.get(store))).as(store).isZero();
    }

    @Test
    void shouldSelectAndEraseNothingForAnotherPersonOrAPersonWithoutAnAccount() {
        Question own = personalQuestion(student);
        Question asked = teamQuestion(student);
        orderingRow(student);

        for (String store : STORES) {
            var contributor = store(store);
            assertThat(as(classmate, () -> contributor.select(scope(classmate))).rows())
                    .as(store)
                    .isEmpty();
            assertThat(erase(store, classmate)).as(store).isZero();
            var nobody = new PersonScope(null, List.of(), List.of());
            assertThat(contributor.select(nobody).rows()).as(store).isEmpty();
            assertThat(inTransaction(() -> contributor.erase(new PersonDataSelection(List.of()), nobody)))
                    .as(store)
                    .isZero();
        }

        for (String store : STORES)
            assertThat(count(store, own.get(store))).as(store).isOne();
        for (String store : TEAM_QUESTION_STORES)
            assertThat(count(store, asked.get(store))).as("team " + store).isOne();
    }

    @Test
    void shouldEraseARowAdmittedAfterThePreviewAndChangeNothingWhenRunAgain() {
        var selections = STORES.stream().map(store -> select(store, student)).toList();
        Question own = personalQuestion(student);
        Question asked = teamQuestion(student);
        orderingRow(student);

        for (int index = 0; index < STORES.size(); index++) {
            String store = STORES.get(index);
            var selection = selections.get(index);
            assertThat(as(student, () -> store(store).erase(selection, scope(student))))
                    .as(store)
                    .isEqualTo(store.equals("mentor_event") || store.equals("mentor_owner") ? 1L : 2L);
        }

        for (String store : STORES) {
            assertThat(count(store, own.get(store))).as(store).isZero();
            assertThat(erase(store, student)).as("again " + store).isZero();
        }
        assertThat(count("mentor_source", asked.get("mentor_source"))).isZero();
    }

    /**
     * A preview lists exactly what the erasure then deletes, store by store, also when an earlier release froze the
     * request without the mentor stores.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEraseExactlyWhatThePreviewCountsInEachStore(boolean admittedByAnEarlierRelease) {
        Question own = personalQuestion(student);
        Question asked = teamQuestion(student);
        Review sealed = personalReview(student);
        orderingRow(student);
        Review kept = teamReview();
        Question colleagues = teamQuestion(classmate);
        long administrator = administrator();

        var preview = personData.preview(administrator, student, List.of());
        UUID id = Objects.requireNonNull(preview.request().getId());
        Map<String, Long> counts =
                mapper.readValue(Objects.requireNonNull(preview.request().getCountsJson()), new TypeReference<>() {});
        personData.requestErasure(id, administrator, true, false);
        if (admittedByAnEarlierRelease) {
            var selections =
                    mapper.readValue(Objects.requireNonNull(preview.request().getSelectionsJson()), ObjectNode.class);
            STORES.forEach(selections::remove);
            owner.update("UPDATE person_data_request SET selections_json=? WHERE id=?", selections.toString(), id);
        }
        personData.run(id);

        var completed = personData.get(id).request();
        assertThat(completed.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        var receipts = PersonDataReceiptCounts.of(mapper, Objects.requireNonNull(completed.getCompletedJson()));
        // The person's question and sealed review, and the question that the person asked the team.
        assertThat(counts)
                .as("the preview's counts")
                .containsEntry("mentor_event", 2L)
                .containsEntry("mentor_attempt_basis_edge", 3L)
                .containsEntry("mentor_attempt_basis", 3L)
                .containsEntry("mentor_attempt", 3L)
                .containsEntry("mentor_request", 3L)
                .containsEntry("mentor_source", 2L)
                .containsEntry("mentor_owner", 1L);
        for (String store : STORES) assertThat(receipts.get(store)).as(store).isEqualTo(counts.get(store));
        for (String store : STORES)
            assertThat(count(store, own.get(store))).as(store).isZero();
        for (String store : TEAM_QUESTION_STORES)
            assertThat(count(store, asked.get(store)))
                    .as("the person's team " + store)
                    .isZero();
        for (String store : REVIEW_STORES) {
            assertThat(count(store, sealed.get(store)))
                    .as("the person's sealed " + store)
                    .isZero();
            assertThat(count(store, kept.get(store)))
                    .as("the team's sealed " + store)
                    .isOne();
        }
        assertThat(count("mentor_source", colleagues.get("mentor_source"))).isOne();
    }

    /**
     * An erasure step locks the person's sources and requests before it deletes a row, team questions included, as
     * intake and the workspace purge lock them. A writer that holds one waits, or fails its NOWAIT lock.
     */
    @Test
    void shouldLockThePersonsSourcesAndRequestsBeforeItDeletes() {
        Question asked = teamQuestion(student);
        Question own = personalQuestion(student);
        var store = store("mentor_event");
        var selection = select("mentor_event", student);

        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            owners.ofJob(student);
            store.erase(selection, scope(student));
            for (String table : List.of("mentor_source", "mentor_request")) {
                for (Question question : List.of(asked, own)) {
                    String row = question.get(table);
                    assertThatThrownBy(() -> owner.queryForList(
                                    "SELECT id FROM " + table + " WHERE id::text = ? FOR UPDATE NOWAIT", row))
                            .as("%s %s", table, row)
                            .isInstanceOf(DataAccessException.class);
                }
            }
            status.setRollbackOnly();
        });
    }

    @Test
    void shouldLeaveTheLeaseTokenAndTheReadersOutOfAnAttemptsExport() {
        Question own = personalQuestion(student);
        Question asked = teamQuestion(student);
        owner.update(
                "UPDATE mentor_attempt SET lease_token = gen_random_uuid(), observed_epoch = 1, observed_at = now(),"
                        + " observed_reader_epoch = 1, observed_readers = ARRAY['U-reader'] WHERE id IN (?, ?)",
                own.attempt(),
                asked.attempt());
        var store = store("mentor_attempt");

        var records = as(student, () -> PersonDataBundles.records(store, store.select(scope(student)), scope(student)));

        assertThat(records)
                .extracting(record -> record.path("id").asString())
                .containsExactlyInAnyOrder(own.get("mentor_attempt"), asked.get("mentor_attempt"));
        assertThat(records).allSatisfy(record -> {
            assertThat(record.has("lease_token")).isFalse();
            assertThat(record.has("observed_readers")).isFalse();
        });
    }

    /** B4: a person's export carries the terms that admission froze on their attempt's personal route. */
    @Test
    void shouldExportThePersonalRouteTermsOfAnAttempt() {
        Question own = personalQuestion(student);
        owner.update("""
                UPDATE mentor_attempt SET route_payer = 'PERSONAL_PURSE', route_model_id = 7, route_connection_id = 9,
                    route_tier = 'CLOUD', route_price_id = 11, route_context_window_tokens = 128000,
                    route_max_output_tokens = 4096, route_model_catalog = 'INSTANCE'
                WHERE id = ?
                """, own.attempt());
        var store = store("mentor_attempt");

        var records = as(student, () -> PersonDataBundles.records(store, store.select(scope(student)), scope(student)));

        var record = records.stream()
                .filter(each -> each.path("id").asString().equals(own.get("mentor_attempt")))
                .findFirst()
                .orElseThrow();
        assertThat(record.path("route_model_catalog").asString()).isEqualTo("INSTANCE");
        assertThat(record.path("route_tier").asString()).isEqualTo("CLOUD");
        assertThat(record.path("route_price_id").asLong()).isEqualTo(11);
        assertThat(record.path("route_context_window_tokens").asInt()).isEqualTo(128000);
        assertThat(record.path("route_max_output_tokens").asInt()).isEqualTo(4096);
    }

    /**
     * A question's rows, by the key of each store: its source, its request with one attempt, an event when it has one,
     * and the asker's ordering row.
     */
    private record Question(
            UUID source,
            UUID request,
            UUID attempt,
            @Nullable UUID event,
            long account) {
        String get(String table) {
            return switch (table) {
                case "mentor_source" -> source.toString();
                case "mentor_request" -> request.toString();
                case "mentor_attempt", "mentor_attempt_basis", "mentor_attempt_basis_edge" -> attempt.toString();
                case "mentor_event" -> Objects.requireNonNull(event).toString();
                case "mentor_owner" -> Long.toString(account);
                default -> throw new IllegalArgumentException(table);
            };
        }
    }

    /**
     * A sealed review's rows: its event, its request, and the request's attempt with its basis. It has no source or
     * ordering row.
     */
    private record Review(UUID event, UUID request, UUID attempt) {
        String get(String table) {
            return switch (table) {
                case "mentor_event" -> event.toString();
                case "mentor_request" -> request.toString();
                case "mentor_attempt", "mentor_attempt_basis", "mentor_attempt_basis_edge" -> attempt.toString();
                default -> "";
            };
        }
    }

    /** A Slack question that the person asked the mentor, with its request, attempt and message event. */
    private Question personalQuestion(long account) {
        UUID source = source(account, "SLACK", 7L, "PERSONAL", null, null);
        UUID request = messageRequest(account, source, "PERSONAL", null, null, null);
        UUID attempt = attempt(request);
        UUID event = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_event(id, account_id, binding_id, native_event_id, kind, source_id, request_id,
                    disposition, source_ref, occurred_at, received_at)
                VALUES (?, ?, 7, ?, 'MESSAGE', ?, ?, 'OPENED', 'provider-event:1', now(), now())
                """, event, account, event.toString(), source, request);
        return new Question(source, request, attempt, event, account);
    }

    /** A question that the person asked in the team's thread: a team's app source, request and attempt. */
    private Question teamQuestion(long account) {
        UUID review = review();
        UUID source = source(account, "APP", null, "TEAM", team, review);
        UUID request = messageRequest(account, source, "TEAM", team, workspace, review);
        return new Question(source, request, attempt(request), null, account);
    }

    private void orderingRow(long account) {
        owner.update("INSERT INTO mentor_owner(account_id, created_at) VALUES (?, now())", account);
    }

    /** A person's sealed review: the event belongs to the reviewed author, and so do its request and attempt. */
    private Review personalReview(long account) {
        return sealedReview(account, "PERSONAL", null);
    }

    /** A team's sealed review: its event, request and attempt name no person. */
    private Review teamReview() {
        return sealedReview(null, "TEAM", team);
    }

    private Review sealedReview(@Nullable Long account, String ownerKind, @Nullable UUID owningTeam) {
        UUID review = review();
        UUID event = UUID.randomUUID();
        UUID request = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_request(id, account_id, version, state, opened_at, deadline, owner_kind, team_id,
                    workspace_id, kind, event_id, review_id)
                VALUES (?, ?, 1, 'OPEN', now(), now() + interval '1 hour', ?, ?, ?, 'REVIEW', ?, ?)
                """, request, account, ownerKind, owningTeam, workspace, event, review);
        owner.update(
                """
                INSERT INTO mentor_event(id, account_id, kind, request_id, disposition, workspace_id, review_id,
                    job_id, admission_digest, occurred_at, received_at, owner_kind, team_id)
                VALUES (?, ?, 'REVIEW_SEALED', ?, 'OPENED', ?, ?, ?, ?, now(), now(), ?, ?)
                """,
                event,
                account,
                request,
                workspace,
                review,
                UUID.randomUUID(),
                "a".repeat(64),
                ownerKind,
                owningTeam);
        return new Review(event, request, attempt(request));
    }

    private UUID source(
            long account,
            String transport,
            @Nullable Long binding,
            String ownerKind,
            @Nullable UUID owningTeam,
            @Nullable UUID review) {
        UUID source = UUID.randomUUID();
        owner.update(
                """
                INSERT INTO mentor_source(id, account_id, binding_id, workspace_id, container_id, native_message_id,
                    producer, revision, state, transport, owner_kind, team_id, review_id)
                VALUES (?, ?, ?, ?, 'T1', ?, 'MENTOR', '1700000000.000100', 'LIVE', ?, ?, ?, ?)
                """, source, account, binding, workspace, source.toString(), transport, ownerKind, owningTeam, review);
        return source;
    }

    private UUID messageRequest(
            long account,
            UUID source,
            String ownerKind,
            @Nullable UUID owningTeam,
            @Nullable Long teamWorkspace,
            @Nullable UUID review) {
        UUID request = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_request(id, account_id, source_id, version, state, audience_transport,
                    audience_container_id, scope_account_generation, scope_reader_epoch, scope_consent_epoch,
                    scope_authority, opened_at, deadline, admitted_revision, admitted_source_ref, owner_kind, team_id,
                    workspace_id, review_id)
                VALUES (?, ?, ?, 1, 'OPEN', 'APP', 'T1', 1, 1, 1, 'PERSONAL', now(), now() + interval '1 hour',
                    '1700000000.000100', 'app-message:1', ?, ?, ?, ?)
                """, request, account, source, ownerKind, owningTeam, teamWorkspace, review);
        return request;
    }

    /**
     * The attempt copies its request's owner, as the attempt writer does, and so do its basis and the basis's one edge:
     * the message that the attempt read.
     */
    private UUID attempt(UUID request) {
        UUID attempt = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_attempt(id, account_id, request_id, request_version, work_class, state, claims,
                    lease_epoch, due_at, deadline, created_at, owner_kind, team_id, workspace_id)
                SELECT ?, account_id, id, 1, 'INTERACTIVE', 'QUEUED', 0, 0, now(), now() + interval '1 hour', now(),
                    owner_kind, team_id, workspace_id FROM mentor_request WHERE id = ?
                """, attempt, request);
        owner.update("""
                INSERT INTO mentor_attempt_basis(attempt_id, account_id, owner_kind, team_id, workspace_id, recorded_at)
                SELECT id, account_id, owner_kind, team_id, workspace_id, now() FROM mentor_attempt WHERE id = ?
                """, attempt);
        owner.update("""
                INSERT INTO mentor_attempt_basis_edge(attempt_id, ordinal, account_id, owner_kind, team_id, workspace_id,
                    kind, ref_id, ref_revision, bounded)
                SELECT attempt_id, 0, account_id, owner_kind, team_id, workspace_id, 'MESSAGE', ?, '1', false
                FROM mentor_attempt_basis WHERE attempt_id = ?
                """, "message-" + attempt, attempt);
        return attempt;
    }

    private UUID review() {
        Long item = owner.queryForObject(
                """
                INSERT INTO item(workspace_id, kind, source_id, created_at) VALUES (?, 'test.item', ?, now())
                RETURNING id
                """, Long.class, workspace, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        UUID review = UUID.randomUUID();
        owner.update("""
                INSERT INTO review(id, workspace_id, item_id,item_kind, kind, item_version, origin, ordered_at, version_kind,
                    audience)
                VALUES (?, ?, ?,(SELECT kind FROM item WHERE id=? AND workspace_id=?), 'ITEM', 'test:1', 'REQUEST', now(), 'ITEM_REVISION', 'PERSONAL')
                """, review, workspace, item, item, workspace);
        return review;
    }

    private PersonDataContributor store(String name) {
        return catalog.contributors().stream()
                .filter(store -> store.store().equals(name))
                .findFirst()
                .orElseThrow();
    }

    /** The preview binds the person, as the person-data job does. */
    private PersonDataSelection select(String store, long account) {
        return as(account, () -> store(store).select(scope(account)));
    }

    /** One erasure step: its own transaction, with the person bound. */
    private long erase(String store, long account) {
        var contributor = store(store);
        return as(account, () -> contributor.erase(contributor.select(scope(account)), scope(account)));
    }

    /** The selected keys: an id, a basis's or edge's attempt, or an ordering row's account. */
    private static List<String> keys(PersonDataSelection selection) {
        return selection.rows().stream()
                .map(row -> Objects.requireNonNull(
                        row.columns().get(keyColumn(row.columns().keySet()))))
                .toList();
    }

    private static String keyColumn(Set<String> columns) {
        return columns.contains("id") ? "id" : columns.contains("attempt_id") ? "attempt_id" : "account_id";
    }

    private <T> T as(long account, Supplier<T> work) {
        return inTransaction(() -> {
            owners.ofJob(account);
            return work.get();
        });
    }

    /** One owner function call as the application, in the caller's transaction and binding. */
    private long call(String sql, long account) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, account));
    }

    private <T> T inTransaction(Supplier<T> work) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> work.get()));
    }

    private static PersonScope scope(long account) {
        return new PersonScope(account, List.of(), List.of());
    }

    /** The rows of the table with the key that {@link Question#get} gives. */
    private int count(String table, String key) {
        String column = switch (table) {
            case "mentor_owner" -> "account_id";
            case "mentor_attempt_basis", "mentor_attempt_basis_edge" -> "attempt_id";
            default -> "id";
        };
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT count(*) FROM " + table + " WHERE " + column + "::text = ?", Integer.class, key));
    }

    private long account() {
        return Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
    }

    private long administrator() {
        var administrator = AccountFixtures.withStatus("Operator", Account.Status.ACTIVE);
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        return Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
    }
}
