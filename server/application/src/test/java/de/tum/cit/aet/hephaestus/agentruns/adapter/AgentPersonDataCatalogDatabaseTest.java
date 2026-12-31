package de.tum.cit.aet.hephaestus.agentruns.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipWorkspaces;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.accounts.privacy.TestDataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonFeedbackAnswerRedaction;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RunningActions;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SourceItems;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SourceItems.Match;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.mentor.adapter.privacy.PersonBindings;
import de.tum.cit.aet.hephaestus.mentor.adapter.privacy.PracticesPersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyCleanupCustody;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyLocations;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackResultErasure;
import de.tum.cit.aet.hephaestus.operations.productfeedback.adapter.ReportPersonalSources;
import de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture;
import de.tum.cit.aet.hephaestus.reviews.adapter.ReviewPersonalSources;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardReviewRequesters;
import de.tum.cit.aet.hephaestus.reviews.spi.MigratedProofText;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integrations.outline.adapter.OutlineDocumentImportsAdapter;
import de.tum.cit.aet.hephaestus.work.item.SourceItemsAdapter;
import de.tum.cit.aet.hephaestus.work.spi.RecordedScmWork;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@Tag("database")
class AgentPersonDataCatalogDatabaseTest {
    private static SourceItems sources(NamedParameterJdbcTemplate jdbc) {
        return new SourceItemsAdapter(jdbc, new OutlineDocumentImportsAdapter(jdbc));
    }

    @Test
    void shouldFindTheReviewedSourceAndItsRemovedChildButNotASecondGeneration() throws Exception {
        var database = PracticeMigrationFixture.migratedDatabase("prod");
        var jdbc = new NamedParameterJdbcTemplate(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
        var sources = sources(jdbc);
        var ids = List.of(992109L);
        var reviews = new ReviewPersonalSources(jdbc, sources);
        // The review mirror is gone. Its removed item still identifies its parent for erasure.
        assertThat(jdbc.getJdbcTemplate().queryForList("""
                SELECT p.connection_id FROM item c
                JOIN item p ON (p.workspace_id,p.id)=(c.workspace_id,c.parent_id)
                WHERE c.workspace_id=992101 AND c.id=5 AND c.removed_at IS NOT NULL
                  AND c.connection_id IS NULL AND c.source_tool IS NULL
                """, Long.class)).containsExactly(992700L);
        assertThat(reviews.reviewIds(null, ids, List.of(), List.of()))
                .containsExactlyInAnyOrderElementsOf(reviewIds(111, 112, 113, 601, 602, 603, 604, 605, 606, 621));
        assertThat(reviews.reviewIds(null, List.of(), ids, ids)).isEmpty();

        jdbc.getJdbcTemplate().update("""
                INSERT INTO item(id,workspace_id,kind,source_id,parent_id,created_at,removed_at,connection_id,source_tool)
                SELECT 993701,workspace_id,'chat.thread',992110,id,now(),now(),connection_id,source_tool
                FROM item WHERE workspace_id=992101 AND id=4
                """);
        jdbc.getJdbcTemplate().update("""
                INSERT INTO item(id,workspace_id,kind,source_id,parent_id,created_at,connection_id,source_tool)
                SELECT 993702,workspace_id,'chat.thread',992109,id,now(),connection_id,source_tool
                FROM item WHERE workspace_id=992101 AND id=993701
                """);
        jdbc.getJdbcTemplate().update("""
                INSERT INTO item(id,workspace_id,kind,source_id,created_at) VALUES
                    (993703,992201,'chat.thread',992109,now()),
                    (993704,992101,'docs.document',992109,now())
                """);
        jdbc.getJdbcTemplate().update("""
                INSERT INTO item(id,workspace_id,kind,source_id,parent_id,created_at,removed_at)
                VALUES (993705,992101,'chat.thread',992111,5,now(),now())
                """);
        assertThat(sources.find(ids, List.of(), List.of()))
                .containsExactlyInAnyOrder(
                        new Match(992101, 3, true),
                        new Match(992101, 4, true),
                        new Match(992101, 5, false),
                        new Match(992101, 993701, false));
        assertThat(sources.find(List.of(), List.of(), ids)).isEmpty();
        assertThat(sources.find(ids, List.of(992110L), ids))
                .containsExactlyInAnyOrder(
                        new Match(992101, 3, true),
                        new Match(992101, 4, true),
                        new Match(992101, 5, false),
                        new Match(992101, 993701, true),
                        new Match(992101, 993702, false));
        assertThat(sources.find(List.of(), ids, List.of()))
                .containsExactlyInAnyOrder(new Match(992101, 993702, true), new Match(992201, 993703, true));

        // A live child must still match its parent's connection.
        assertThat(jdbc.getJdbcTemplate().update("""
                UPDATE item SET removed_at=NULL
                WHERE workspace_id=992101 AND id=5 AND connection_id IS NULL AND removed_at IS NOT NULL
                """)).isOne();
        assertThat(sources.find(ids, List.of(), List.of()))
                .extracting(Match::itemId)
                .containsExactlyInAnyOrder(3L, 4L, 993701L);
    }

    @Test
    void shouldExportAndEraseAnswersAndProductRowsAgainstTheCutoverSchema() throws Exception {
        var database = PracticeMigrationFixture.migratedDatabase("prod");
        var jdbc = new NamedParameterJdbcTemplate(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
        var plain = jdbc.getJdbcTemplate();
        var mapper = JsonMapper.builder().findAndAddModules().build();
        var person = new PersonScope(992106L, List.of(), List.of(992103L));

        var runs = mock(AgentRuns.class);
        var lateFeedback = mock(FeedbackResultErasure.class);
        var products = products(jdbc, mapper, lateFeedback);
        var runtime = new AgentPersonDataCatalog(
                jdbc,
                mapper,
                runs,
                new ReviewPersonalSources(jdbc, sources(jdbc)),
                products,
                new ReportPersonalSources(jdbc));
        UUID ownAnswer = UUID.randomUUID();
        UUID anotherAnswer = UUID.randomUUID();
        long otherAccount = Objects.requireNonNull(plain.queryForObject(
                "INSERT INTO account(display_name) VALUES ('Other asker') RETURNING id", Long.class));
        String answer = """
                INSERT INTO agent_run(id, account_id, holder, kind, band, concurrency_key, deadline, authorization_stamp)
                VALUES (?, ?, 'SERVER', 'ANSWER', 'INTERACTIVE', ?, now() + interval '1 hour', '{"account":0}')
                """;
        plain.update(answer, ownAnswer, person.accountId(), "place:" + UUID.randomUUID());
        plain.update(answer, anotherAnswer, otherAccount, "place:" + UUID.randomUUID());
        var answers = runtime.contributors().stream()
                .filter(store -> store.store().equals("agent_run"))
                .findFirst()
                .orElseThrow();
        assertThat(answers.select(person).rows())
                .singleElement()
                .satisfies(row -> assertThat(row.columns()).containsEntry("id", ownAnswer.toString()));
        assertThat(PersonDataBundles.records(answers, answers.select(person), person))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.propertyNames())
                            .containsExactlyInAnyOrder("kind", "state", "created_at", "started_at", "ended_at");
                    assertThat(row.path("kind").asString()).isEqualTo("ANSWER");
                });
        var stores = new ArrayList<PersonDataContributor>(runtime.contributors());
        stores.addAll(products.contributors());
        var frozen = stores.stream()
                .map(store -> new Selected(store, store.select(person)))
                .toList();
        frozen.forEach(entry -> PersonDataBundles.records(entry.store(), entry.selection(), person));
        frozen.forEach(entry -> entry.store().prepareErasure(entry.selection(), person));
        var transactions = new TransactionTemplate(
                new DataSourceTransactionManager(Objects.requireNonNull(plain.getDataSource())));
        transactions.executeWithoutResult(transaction -> frozen.stream()
                .sorted(Comparator.comparingInt(
                        entry -> TestDataOwner.position(entry.store().store())))
                .forEach(entry -> entry.store().erase(entry.selection(), person)));
        assertThat(plain.queryForList(
                        "SELECT id FROM agent_run WHERE id IN (?, ?)", UUID.class, ownAnswer, anotherAnswer))
                .containsExactly(anotherAnswer);
        verify(runs).cancelPersonalAnswers(992106L);
        assertThat(plain.queryForList(
                        "SELECT id FROM result WHERE id=?",
                        UUID.class,
                        UUID.fromString("00000000-0000-0000-0000-000000992141")))
                .isEmpty();
        // The feedback store hands the person's feedback to the lineage erasure, which its own tests cover.
        verify(lateFeedback)
                .delete(
                        eq(992101L),
                        eq(Set.of()),
                        argThat(ids -> ids.contains(UUID.fromString("00000000-0000-0000-0000-000000992161"))));
    }

    @Test
    void shouldExportAndDetachOnlyThePersonsCallsIncludingADraftOpenedAfterPreview() throws Exception {
        var database = PracticeMigrationFixture.migratedDatabase("prod");
        var jdbc = new NamedParameterJdbcTemplate(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
        var plain = jdbc.getJdbcTemplate();
        var catalog = catalog(jdbc, sources(jdbc));
        var person = new PersonScope(992106L, List.of(), List.of(), List.of(), List.of(), List.of(992109L));
        UUID report = UUID.randomUUID();
        UUID settled = UUID.randomUUID();
        UUID unused = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        plain.update("""
            INSERT INTO product_feedback(id,account_id,kind,message,submission_minute,created_at)
            VALUES (?,992106,'BUG','Open',now(),now()), (?,992106,'BUG','Settled',now()-interval '1 minute',now()),
                   (?,992106,'BUG','Unused',now()-interval '2 minutes',now()), (?,992107,'BUG','Other',now(),now())
            """, report, settled, unused, other);
        UUID conversation = UUID.randomUUID();
        plain.update("""
            INSERT INTO conversation(id,workspace_id,account_id,created_at,last_activity_at)
            VALUES (?,992101,992106,now(),now())
            """, conversation);
        UUID turn = turn(plain, conversation);
        UUID waiting = turn(plain, conversation);
        UUID personal = UUID.randomUUID();
        UUID otherCall = UUID.randomUUID();
        UUID copiedReview = UUID.fromString("00000000-0000-0000-0000-000000992112");
        UUID copiedRun = UUID.randomUUID();
        plain.update("""
            INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,model_kind,
                call_state,review_id,payer_account_id,occurred_at,started_at)
            VALUES (gen_random_uuid(),NULL,'REPORT_DRAFT','PRODUCT_FEEDBACK_DRAFT',?,'CHAT','SETTLED',NULL,NULL,now(),now()),
                   (gen_random_uuid(),NULL,'REPORT_DRAFT','PRODUCT_FEEDBACK_DRAFT',?,'CHAT','SETTLED',NULL,NULL,now(),now()),
                   (gen_random_uuid(),992101,'CONVERSATION_TURN','CONVERSATION_TURN',?,'CHAT','ENDED',NULL,NULL,now(),now()),
                   (gen_random_uuid(),992201,'CONVERSATION_TURN','CONVERSATION_TURN',?,'CHAT','ENDED',NULL,NULL,now(),now()),
                   (gen_random_uuid(),992101,'PRACTICE_REVIEW','REVIEW_JOB',?,'CHAT','ENDED',?,NULL,now(),now()),
                   (?,NULL,'PERSONAL_CONVERSATION','PERSONAL_CONVERSATION',gen_random_uuid(),'CHAT','ENDED',NULL,992106,now(),now()),
                   (?,NULL,'PERSONAL_CONVERSATION','PERSONAL_CONVERSATION',?,'CHAT','ENDED',NULL,992107,now(),now())
            """, settled, other, turn, turn, copiedRun, copiedReview, personal, otherCall, report);
        var ledger = catalog.contributors().stream()
                .filter(store -> store.store().equals("llm_usage_event"))
                .findFirst()
                .orElseThrow();
        var withoutAccount = new PersonScope(null, List.of(), List.of(), List.of(), List.of(), person.scmArtifactIds());
        var copiedSource = Map.of("source_id", copiedRun.toString(), "workspace_id", "992101");
        assertThat(ledger.select(withoutAccount).rows()).containsExactly(new PersonDataSelection.RowKey(copiedSource));
        var preview = ledger.select(person);
        assertThat(preview.rows())
                .extracting(PersonDataSelection.RowKey::columns)
                .containsExactlyInAnyOrder(
                        copiedSource,
                        Map.of("source_id", report.toString()),
                        Map.of("source_id", settled.toString()),
                        Map.of("source_id", unused.toString()),
                        Map.of("source_id", turn.toString(), "workspace_id", "992101"),
                        Map.of("source_id", turn.toString(), "workspace_id", "992201"),
                        Map.of("source_id", waiting.toString(), "workspace_id", "992101"),
                        Map.of("personal_call_id", personal.toString()));
        UUID run = UUID.randomUUID();
        plain.update("""
            INSERT INTO agent_run(id,kind,band,concurrency_key,state,lease_epoch,started_at,leased_until,deadline)
            VALUES (?,'DRAFT_REPORT','BACKGROUND',?,'LEASED',1,clock_timestamp(),
                clock_timestamp()+interval '2 minutes',clock_timestamp()+interval '10 minutes')
            """, run, "draft:" + report + ":1");
        UUID call = UUID.randomUUID();
        plain.update("""
            INSERT INTO llm_usage_event(id,job_type,source_type,source_id,source_attempt,model_kind,funding_source,
                run_id,lease_epoch,initial_pricing_state,pricing_state,call_state,occurred_at,started_at)
            VALUES (?,'REPORT_DRAFT','PRODUCT_FEEDBACK_DRAFT',?,1,'CHAT','INSTANCE',?,1,'UNPRICED','UNPRICED','OPEN',
                clock_timestamp(),clock_timestamp())
            """, call, report, run);
        assertThat(PersonDataBundles.records(ledger, preview, person)).anySatisfy(row -> {
            assertThat(row.path("source_id").asString()).isEqualTo(report.toString());
            assertThat(row.path("calls").get(0).path("id").asString()).isEqualTo(call.toString());
        });
        assertThat(ledger.select(person)).isEqualTo(preview);
        assertThat(ledger.erase(preview, person)).isEqualTo(8);
        assertThat(plain.queryForList(
                        "SELECT source_id FROM llm_usage_event WHERE source_id IN (?,?,?,?,?)",
                        UUID.class,
                        copiedRun,
                        turn,
                        settled,
                        report,
                        other))
                .containsExactlyInAnyOrder(other, report);
        assertThat(plain.queryForMap("SELECT source_id, payer_account_id FROM llm_usage_event WHERE id=?", otherCall))
                .containsEntry("source_id", report)
                .containsEntry("payer_account_id", 992107L);
        assertThat(plain.queryForMap("SELECT source_id, payer_account_id FROM llm_usage_event WHERE id=?", personal))
                .containsEntry("source_id", null)
                .containsEntry("payer_account_id", null);
        assertThat(plain.queryForObject("SELECT call_state FROM llm_usage_event WHERE id=?", String.class, call))
                .isEqualTo("SETTLED");
        assertThat(plain.queryForObject(
                        "SELECT measurement_verification FROM llm_usage_event WHERE id=?", String.class, call))
                .isEqualTo("UNVERIFIABLE");
        assertThat(plain.queryForObject("SELECT unreported_calls FROM llm_usage_event WHERE id=?", Integer.class, call))
                .isEqualTo(1);
        assertThat(plain.queryForObject("SELECT source_id FROM llm_usage_event WHERE id=?", UUID.class, call))
                .isNotEqualTo(report);
        plain.update("UPDATE llm_usage_event SET call_state='ENDED',input_tokens=11 WHERE id=?", call);
        assertThat(plain.queryForObject("SELECT input_tokens FROM llm_usage_event WHERE id=?", Long.class, call))
                .isEqualTo(11);
    }

    /**
     * A mentor attempt's call names the review it answers, so a person's erasure selects it through that review, as it
     * selects the review's own job calls, and detaches it: a new source id and no review, with its cost kept.
     */
    @Test
    void shouldSelectAndDetachAMentorAttemptsCallsThroughTheReviewItAnswers() throws Exception {
        var database = PracticeMigrationFixture.migratedDatabase("prod");
        var jdbc = new NamedParameterJdbcTemplate(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
        var plain = jdbc.getJdbcTemplate();
        var catalog = catalog(jdbc, sources(jdbc));
        var job = UUID.fromString("00000000-0000-0000-0000-000000992111");
        // In migrated history the review has the ID of the job that produced its results.
        UUID review = job;
        long workspace = 992101;
        UUID attempt = UUID.randomUUID();
        UUID call = UUID.randomUUID();
        plain.update("""
            INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,source_attempt,review_id,
                model_kind,funding_source,initial_pricing_state,pricing_state,call_state,settle_after,cost_bound_usd,
                occurred_at,started_at)
            VALUES (?,?,'MENTOR_ATTEMPT','MENTOR_ATTEMPT',?,2,?,'CHAT','WORKSPACE','UNPRICED','UNPRICED','OPEN',
                clock_timestamp()+interval '5 minutes',0.25,clock_timestamp(),clock_timestamp())
            """, call, workspace, attempt, review);
        UUID step = UUID.randomUUID();
        UUID stepCall = UUID.randomUUID();
        plain.update("""
            INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,source_attempt,review_id,
                model_kind,practice_id,review_step_id,pricing_state,cost_usd,occurred_at,started_at)
            VALUES (?,?,'PRACTICE_REVIEW','REVIEW_JOB',?,0,?,'CHAT',11,?,'PRICED',0.10,now(),now())
            """, stepCall, workspace, job, review, step);
        var person = new PersonScope(992106L, List.of(), List.of(992103L));
        var ledger = catalog.contributors().stream()
                .filter(store -> store.store().equals("llm_usage_event"))
                .findFirst()
                .orElseThrow();

        var selection = ledger.select(person);
        assertThat(selection.rows())
                .anySatisfy(row -> assertThat(row.columns()).containsEntry("source_id", attempt.toString()));
        assertThat(PersonDataBundles.records(ledger, selection, person)).anySatisfy(source -> {
            assertThat(source.path("source_id").asString()).isEqualTo(job.toString());
            assertThat(source.path("calls")).anySatisfy(receipt -> {
                assertThat(receipt.path("review_step_id").asString()).isEqualTo(step.toString());
                assertThat(receipt.path("practice_id").asLong()).isEqualTo(11);
            });
        });
        ledger.erase(selection, person);
        assertThat(plain.queryForMap(
                        "SELECT review_step_id, review_id, cost_usd FROM llm_usage_event WHERE id=?", stepCall))
                .containsEntry("review_step_id", null)
                .containsEntry("review_id", null)
                .hasEntrySatisfying(
                        "cost_usd", cost -> assertThat((BigDecimal) cost).isEqualByComparingTo("0.10"));

        assertThat(plain.queryForObject("SELECT source_id FROM llm_usage_event WHERE id=?", UUID.class, call))
                .isNotEqualTo(attempt);
        assertThat(plain.queryForList("SELECT review_id FROM llm_usage_event WHERE id=?", UUID.class, call))
                .containsExactly((UUID) null);
        assertThat(plain.queryForObject(
                        "SELECT cost_bound_usd FROM llm_usage_event WHERE id=?", BigDecimal.class, call))
                .isEqualByComparingTo("0.25");
    }

    /** A review of the current engine has no job: its calls name the run as their source and the review itself. */
    @Test
    void shouldSelectAndDetachTheCallsOfAReviewWithoutAJobAndSettleTheOpenOne() throws Exception {
        var database = PracticeMigrationFixture.migratedDatabase("prod");
        var jdbc = new NamedParameterJdbcTemplate(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
        var plain = jdbc.getJdbcTemplate();
        var review = UUID.fromString("00000000-0000-0000-0000-000000992113");
        var otherReview = UUID.fromString("00000000-0000-0000-0000-000000992112");
        plain.update("UPDATE review SET requested_by_id=992106 WHERE id=?", review);
        UUID run = UUID.randomUUID();
        UUID ended = UUID.randomUUID();
        UUID open = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        plain.update("""
            INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,source_attempt,review_id,
                model_kind,runtime_call,call_state,pricing_state,cost_usd,cost_bound_usd,occurred_at,started_at)
            VALUES (?,992101,'RUNTIME_REVIEW','REVIEW_JOB',?,1,?,'CHAT','first','ENDED','PRICED',0.10,0.30,now(),now()),
                   (?,992101,'RUNTIME_REVIEW','REVIEW_JOB',?,1,?,'CHAT','second','OPEN','PRICED',0,0.25,now(),now()),
                   (?,992101,'RUNTIME_REVIEW','REVIEW_JOB',?,1,?,'CHAT','first','OPEN','PRICED',0,0.25,now(),now())
            """, ended, run, review, open, run, review, other, UUID.randomUUID(), otherReview);
        var person = new PersonScope(992106L, List.of(), List.of());
        var ledger = catalog(jdbc, sources(jdbc)).contributors().stream()
                .filter(store -> store.store().equals("llm_usage_event"))
                .findFirst()
                .orElseThrow();

        var selection = ledger.select(person);
        assertThat(selection.rows())
                .contains(
                        new PersonDataSelection.RowKey(Map.of("source_id", run.toString(), "workspace_id", "992101")));
        assertThat(PersonDataBundles.records(ledger, selection, person)).anySatisfy(source -> {
            assertThat(source.path("source_id").asString()).isEqualTo(run.toString());
            assertThat(source.path("calls")
                            .valueStream()
                            .map(sent -> sent.path("id").asString()))
                    .containsExactlyInAnyOrder(ended.toString(), open.toString());
        });
        ledger.erase(selection, person);

        assertThat(plain.queryForObject(
                        "SELECT count(*) FROM llm_usage_event WHERE source_id=? OR review_id=?",
                        Long.class,
                        run,
                        review))
                .isZero();
        assertThat(plain.queryForMap("SELECT call_state,cost_usd FROM llm_usage_event WHERE id=?", ended))
                .containsEntry("call_state", "ENDED")
                .hasEntrySatisfying(
                        "cost_usd", cost -> assertThat((BigDecimal) cost).isEqualByComparingTo("0.10"));
        assertThat(plain.queryForMap(
                        "SELECT call_state,pricing_state,cost_usd,cost_bound_usd FROM llm_usage_event WHERE id=?",
                        open))
                .containsEntry("call_state", "SETTLED")
                .containsEntry("pricing_state", "UNPRICED")
                .containsEntry("cost_usd", null)
                .hasEntrySatisfying(
                        "cost_bound_usd", cost -> assertThat((BigDecimal) cost).isEqualByComparingTo("0.25"));
        assertThat(plain.queryForMap("SELECT call_state,review_id FROM llm_usage_event WHERE id=?", other))
                .containsEntry("call_state", "OPEN")
                .containsEntry("review_id", otherReview);
    }

    private static AgentPersonDataCatalog catalog(NamedParameterJdbcTemplate jdbc, SourceItems sources) {
        var mapper = JsonMapper.builder().findAndAddModules().build();
        return new AgentPersonDataCatalog(
                jdbc,
                mapper,
                mock(AgentRuns.class),
                new ReviewPersonalSources(jdbc, sources),
                products(jdbc, mapper, mock(FeedbackResultErasure.class)),
                new ReportPersonalSources(jdbc));
    }

    private static List<UUID> reviewIds(Integer... numbers) {
        return List.of(numbers).stream()
                .map(number -> UUID.fromString("00000000-0000-0000-0000-000000992" + number))
                .toList();
    }

    private static UUID turn(JdbcTemplate jdbc, UUID conversation) {
        UUID run = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO agent_run(id,workspace_id,kind,band,concurrency_key)
            VALUES (?,992101,'TURN','INTERACTIVE',?)
            """, run, "conversation:" + conversation);
        jdbc.update("""
            INSERT INTO conversation_turn(id,workspace_id,conversation_id,account_id,request_id,status,surface,run_id,created_at)
            VALUES (?,992101,?,992106,?,'QUEUED','APP',?,now())
            """, id, conversation, id.toString(), run);
        return id;
    }

    private static PracticesPersonDataCatalog products(
            NamedParameterJdbcTemplate jdbc, ObjectMapper mapper, FeedbackResultErasure lateFeedback) {
        return new PracticesPersonDataCatalog(
                jdbc,
                mapper,
                mock(FeedbackCopyCleanupCustody.class),
                mock(PersonFeedbackAnswerRedaction.class),
                mock(FeedbackCopyLocations.class),
                new PersonBindings(
                        mock(PersonIdentityResolver.class),
                        mock(AccountMembershipWorkspaces.class),
                        mock(ItemIndexService.class),
                        List.of(),
                        mock(BoardReviewRequesters.class),
                        mock(RecordedScmWork.class)),
                lateFeedback,
                mock(MigratedProofText.class),
                mock(RunningActions.class),
                new StaticListableBeanFactory().getBeanProvider(SlackReplyDeletion.class),
                mock(ConversationContextLocks.class),
                mock(OwnerScope.class));
    }

    private record Selected(PersonDataContributor store, PersonDataSelection selection) {}
}
