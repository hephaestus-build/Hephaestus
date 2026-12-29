package de.tum.cit.aet.hephaestus.agentruns.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.description;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipWorkspaces;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.accounts.privacy.TestDataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonConversationReplies;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonFeedbackAnswerRedaction;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SourceItems;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SourceItems.Match;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.spi.JobEvidence;
import de.tum.cit.aet.hephaestus.agentruns.spi.ReviewJobCancellation;
import de.tum.cit.aet.hephaestus.agentruns.spi.ReviewJobSettlement;
import de.tum.cit.aet.hephaestus.mentor.adapter.privacy.PersonBindings;
import de.tum.cit.aet.hephaestus.mentor.adapter.privacy.PracticesPersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyCleanupCustody;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyLocations;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackResultErasure;
import de.tum.cit.aet.hephaestus.operations.productfeedback.adapter.ReportPersonalSources;
import de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture;
import de.tum.cit.aet.hephaestus.reviews.adapter.ReviewPersonalSources;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanReferenceErasure;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardReviewRequesters;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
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
    @Test
    void shouldFindTheReviewedSourceAndItsRemovedChildButNotASecondGeneration() throws Exception {
        var database = PracticeMigrationFixture.migratedDatabase("prod");
        var jdbc = new NamedParameterJdbcTemplate(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
        var sources = new SourceItemsAdapter(jdbc);
        var ids = List.of(992109L);
        var catalog = catalog(jdbc, sources);
        var jobs = catalog.contributors().stream()
                .filter(store -> store.store().equals("review_job"))
                .findFirst()
                .orElseThrow();
        var child = "00000000-0000-0000-0000-000000992112";
        var person = new PersonScope(null, List.of(), List.of(), List.of(), List.of(), ids);
        assertThat(jobs.select(person).rows())
                .containsExactlyInAnyOrderElementsOf(jobKeys(111, 112, 113, 601, 602, 603, 604, 605, 606, 621));
        assertThat(jobs.select(new PersonScope(null, List.of(), List.of(), ids, ids, List.of()))
                        .rows())
                .isEmpty();
        assertThat(jobs.select(new PersonScope(
                                null,
                                List.of(),
                                List.of(),
                                List.of(),
                                List.of(),
                                List.of(),
                                List.of(UUID.fromString(child))))
                        .rows())
                .extracting(row -> row.columns().get("id"))
                .containsExactly(child);

        jdbc.getJdbcTemplate().update("""
                INSERT INTO item(id,workspace_id,kind,source_id,parent_id,created_at,removed_at) VALUES
                    (993701,992101,'docs.document',992109,4,now(),now()),
                    (993702,992101,'chat.thread',992109,993701,now(),null),
                    (993703,992201,'chat.thread',992109,null,now(),null)
                """);
        assertThat(sources.find(ids, List.of(), List.of()))
                .containsExactlyInAnyOrder(
                        new Match(992101, 3, true),
                        new Match(992101, 4, true),
                        new Match(992101, 5, false),
                        new Match(992101, 993701, false));
        assertThat(sources.find(ids, List.of(), ids))
                .containsExactlyInAnyOrder(
                        new Match(992101, 3, true),
                        new Match(992101, 4, true),
                        new Match(992101, 5, false),
                        new Match(992101, 993701, true),
                        new Match(992101, 993702, false));
        assertThat(sources.find(List.of(), ids, List.of()))
                .containsExactlyInAnyOrder(new Match(992101, 993702, true), new Match(992201, 993703, true));
    }

    @Test
    void shouldFindTheTranscriptOfAJobWhoseItemMatchedOnlyAfterPreview() throws Exception {
        var database = PracticeMigrationFixture.migratedDatabase("prod");
        var jdbc = new NamedParameterJdbcTemplate(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
        var sources = mock(SourceItems.class);
        var ids = List.of(992109L);
        when(sources.find(ids, List.of(), List.of()))
                .thenReturn(List.of())
                .thenReturn(List.of(new Match(992101, 5, false)));
        var catalog = catalog(jdbc, sources);
        var transcripts = catalog.contributors().stream()
                .filter(store -> store.store().equals("composer_transcript_part"))
                .findFirst()
                .orElseThrow();
        var person = new PersonScope(null, List.of(), List.of(), List.of(), List.of(), ids);
        var preview = transcripts.select(person);
        assertThat(preview.rows()).isEmpty();
        var part = UUID.randomUUID();
        assertThat(jdbc.getJdbcTemplate().update("""
                INSERT INTO composer_transcript_part(id,workspace_id,run_id,lease_epoch,kind,digest)
                SELECT ?,workspace_id,run_id,1,'REPLY','late' FROM review_job
                WHERE id='00000000-0000-0000-0000-000000992112'
                """, part)).isOne();
        assertThat(transcripts.erase(preview, person)).isOne();
        assertThat(jdbc.getJdbcTemplate().queryForList("SELECT id FROM composer_transcript_part WHERE id=?", part))
                .isEmpty();
    }

    @Test
    void shouldExportAndEraseDeveloperJobsAndProductRowsAgainstTheCutoverSchema() throws Exception {
        var database = PracticeMigrationFixture.migratedDatabase("prod");
        var jdbc = new NamedParameterJdbcTemplate(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
        var plain = jdbc.getJdbcTemplate();
        var mapper = JsonMapper.builder().findAndAddModules().build();
        var cancellation = mock(ReviewJobCancellation.class);
        var noAcknowledgement = catalog(jdbc, new SourceItemsAdapter(jdbc));
        var person = new PersonScope(992106L, List.of(), List.of(992103L));
        var job = UUID.fromString("00000000-0000-0000-0000-000000992111");
        plain.update("""
                UPDATE review_job SET capture='{"unreadIssues":[{"reference":"org/docs#7","reason":"NOT_OPENED"}]}'::jsonb
                WHERE id=?
                """, job);
        var compositionId = plain.queryForObject("""
                INSERT INTO composition_record (id, workspace_id, review_id, job_id, public_review_digest,
                    practice_page_prepared_at, conversation_prepared_at)
                SELECT gen_random_uuid(), workspace_id, review_id, id, repeat('a', 64), now(), now()
                FROM review_job WHERE id = ?
                ON CONFLICT (job_id, workspace_id) DO UPDATE SET public_review_digest = repeat('a', 64),
                    practice_page_prepared_at = now(), conversation_prepared_at = now()
                RETURNING id
                """, UUID.class, job);
        assertThat(compositionId).isNotNull();
        var unacknowledgedStore = noAcknowledgement.contributors().stream()
                .filter(store -> store.store().equals("review_job"))
                .findFirst()
                .orElseThrow();
        var selected = unacknowledgedStore.select(person);
        assertThat(selected.rows())
                .extracting(row -> row.columns().get("id"))
                .contains(job.toString())
                .doesNotContain("00000000-0000-0000-0000-000000992112");
        assertThat(PersonDataBundles.records(unacknowledgedStore, selected, person))
                .allSatisfy(
                        row -> assertThat(row.toString()).doesNotContain("unreadIssues", "org/docs#7", "NOT_OPENED"))
                .anySatisfy(row -> assertThat(row.path("id").asString()).isEqualTo(job.toString()));
        assertThatThrownBy(() -> unacknowledgedStore.prepareErasure(selected, person))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Evidence-copy erasure acknowledgement is unavailable");
        assertThat(plain.queryForObject("SELECT id FROM review_job WHERE id=?", UUID.class, job))
                .isEqualTo(job);

        var runs = mock(AgentRuns.class);
        var lateFeedback = mock(FeedbackResultErasure.class);
        var products = products(jdbc, mapper, lateFeedback);
        var runtime = new AgentPersonDataCatalog(
                jdbc,
                mapper,
                List.of(mock(JobEvidence.class)),
                cancellation,
                mock(ReviewJobSettlement.class),
                runs,
                new ReviewPersonalSources(jdbc, new SourceItemsAdapter(jdbc)),
                products,
                new ReportPersonalSources(jdbc));
        var run = plain.queryForObject("SELECT run_id FROM review_job WHERE id=?", UUID.class, job);
        UUID ownAnswer = UUID.randomUUID();
        UUID anotherAnswer = UUID.randomUUID();
        long otherAccount = Objects.requireNonNull(plain.queryForObject(
                "INSERT INTO account(display_name) VALUES ('Other asker') RETURNING id", Long.class));
        var reviewer = new PersonScope(otherAccount, List.of(), List.of());
        assertThat(unacknowledgedStore.select(reviewer).rows()).isEmpty();
        plain.update("""
                INSERT INTO review_person(workspace_id,review_id,account_id,role)
                SELECT workspace_id,review_id,?,'REVIEWER' FROM review_job WHERE id=?
                """, otherAccount, job);
        assertThat(unacknowledgedStore.select(reviewer).rows()).containsExactlyElementsOf(jobKeys(111));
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
        assertThat(plain.queryForList("SELECT id FROM review_job WHERE id=?", UUID.class, job))
                .isEmpty();
        assertThat(plain.queryForList("SELECT id FROM composition_record WHERE id=?", UUID.class, compositionId))
                .isEmpty();
        assertThat(plain.queryForList(
                        "SELECT id FROM agent_run WHERE id IN (?, ?)", UUID.class, ownAnswer, anotherAnswer))
                .containsExactly(anotherAnswer);
        verify(runs).cancelPersonalAnswers(992106L);
        verify(runs).forget(eq(992101L), argThat(forgotten -> forgotten.contains(Objects.requireNonNull(run))));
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
        assertThat(plain.queryForList(
                        "SELECT id FROM review_job WHERE id=?",
                        UUID.class,
                        UUID.fromString("00000000-0000-0000-0000-000000992112")))
                .containsExactly(UUID.fromString("00000000-0000-0000-0000-000000992112"));
        var copying = runtime.contributors().stream()
                .filter(store -> store.store().equals("review_job"))
                .findFirst()
                .orElseThrow()
                .select(new PersonScope(null, List.of(), List.of(), List.of(), List.of(), List.of(992109L)));
        assertThat(copying.rows())
                .extracting(row -> row.columns().get("id"))
                .contains("00000000-0000-0000-0000-000000992112");
    }

    @Test
    void shouldExportAndDetachOnlyThePersonsCallsIncludingADraftOpenedAfterPreview() throws Exception {
        var database = PracticeMigrationFixture.migratedDatabase("prod");
        var jdbc = new NamedParameterJdbcTemplate(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
        var plain = jdbc.getJdbcTemplate();
        var catalog = catalog(jdbc, new SourceItemsAdapter(jdbc));
        var person = new PersonScope(992106L, List.of(), List.of(), List.of(), List.of(), List.of(992109L));
        var jobs = catalog.contributors().stream()
                .filter(store -> store.store().equals("review_job"))
                .findFirst()
                .orElseThrow();
        // The released history has results and feedback on 111 and 621, results on 601–606,
        // a request on 602, the directly copied item 4 and its removed child 5 (112).
        var subject = new PersonScope(992106L, List.of(), List.of());
        assertThat(jobs.select(subject).rows())
                .containsExactlyInAnyOrderElementsOf(jobKeys(111, 601, 602, 603, 604, 605, 606, 621));
        assertThat(jobs.select(person).rows())
                .containsExactlyInAnyOrderElementsOf(jobKeys(111, 112, 113, 601, 602, 603, 604, 605, 606, 621));
        // Give each of the two remaining jobs a single reason to match, independent of copied work.
        plain.update("UPDATE review SET requested_by_id=992106 WHERE id='00000000-0000-0000-0000-000000992113'");
        plain.update("""
            INSERT INTO feedback(id,workspace_id,review_id,person_account_id,destination,state,body)
            VALUES (gen_random_uuid(),992101,'00000000-0000-0000-0000-000000992112',992106,'PRACTICE_PAGE','READY','Advice')
            """);
        assertThat(jobs.select(subject)).isEqualTo(jobs.select(person));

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
        UUID copiedJob = UUID.fromString("00000000-0000-0000-0000-000000992112");
        plain.update("""
            INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,model_kind,
                call_state,payer_account_id,occurred_at,started_at)
            VALUES (gen_random_uuid(),NULL,'REPORT_DRAFT','PRODUCT_FEEDBACK_DRAFT',?,'CHAT','SETTLED',NULL,now(),now()),
                   (gen_random_uuid(),NULL,'REPORT_DRAFT','PRODUCT_FEEDBACK_DRAFT',?,'CHAT','SETTLED',NULL,now(),now()),
                   (gen_random_uuid(),992101,'CONVERSATION_TURN','CONVERSATION_TURN',?,'CHAT','ENDED',NULL,now(),now()),
                   (gen_random_uuid(),992201,'CONVERSATION_TURN','CONVERSATION_TURN',?,'CHAT','ENDED',NULL,now(),now()),
                   (gen_random_uuid(),992101,'PRACTICE_REVIEW','REVIEW_JOB',?,'CHAT','ENDED',NULL,now(),now()),
                   (?,NULL,'PERSONAL_CONVERSATION','PERSONAL_CONVERSATION',gen_random_uuid(),'CHAT','ENDED',992106,now(),now()),
                   (?,NULL,'PERSONAL_CONVERSATION','PERSONAL_CONVERSATION',?,'CHAT','ENDED',992107,now(),now())
            """, settled, other, turn, turn, copiedJob, personal, otherCall, report);
        var ledger = catalog.contributors().stream()
                .filter(store -> store.store().equals("llm_usage_event"))
                .findFirst()
                .orElseThrow();
        var withoutAccount = new PersonScope(null, List.of(), List.of(), List.of(), List.of(), person.scmArtifactIds());
        var copiedSource = Map.of("source_id", copiedJob.toString(), "workspace_id", "992101");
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
                        copiedJob,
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
        var catalog = catalog(jdbc, new SourceItemsAdapter(jdbc));
        var job = UUID.fromString("00000000-0000-0000-0000-000000992111");
        UUID review = plain.queryForObject("SELECT review_id FROM review_job WHERE id=?", UUID.class, job);
        Long workspace = plain.queryForObject("SELECT workspace_id FROM review_job WHERE id=?", Long.class, job);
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

    @Test
    void shouldCancelAQueuedAndARunningJobBeforeTheErasureAndLeaveAnEndedOne() throws Exception {
        var database = PracticeMigrationFixture.migratedDatabase("prod");
        var jdbc = new NamedParameterJdbcTemplate(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
        var plain = jdbc.getJdbcTemplate();
        var cancellation = mock(ReviewJobCancellation.class);
        var settlement = mock(ReviewJobSettlement.class);
        var catalog = new AgentPersonDataCatalog(
                jdbc,
                JsonMapper.builder().findAndAddModules().build(),
                List.of(mock(JobEvidence.class)),
                cancellation,
                settlement,
                mock(AgentRuns.class),
                new ReviewPersonalSources(jdbc, new SourceItemsAdapter(jdbc)),
                products(jdbc, JsonMapper.builder().build(), mock(FeedbackResultErasure.class)),
                new ReportPersonalSources(jdbc));
        var person = new PersonScope(992106L, List.of(), List.of(992103L));
        var job = UUID.fromString("00000000-0000-0000-0000-000000992111");
        var jobs = catalog.contributors().stream()
                .filter(store -> store.store().equals("review_job"))
                .findFirst()
                .orElseThrow();
        var selection = jobs.select(person);

        jobs.prepareErasure(selection, person);
        verify(cancellation, never()).cancel(992101L, job);
        verify(settlement, never()).settleBeforeRemoval(992101L, job, job);

        for (String status : List.of("QUEUED", "RUNNING")) {
            RuntimeJobTestData.updateJobs(
                    plain,
                    "UPDATE review_job SET status=?, processing_status='NONE', completed_at=NULL WHERE id=?",
                    status,
                    job);
            jobs.prepareErasure(selection, person);
            verify(cancellation, description(status)).cancel(992101L, job);
            verify(settlement, description(status)).settleBeforeRemoval(992101L, job, job);
            clearInvocations(cancellation, settlement);
        }
    }

    private static AgentPersonDataCatalog catalog(NamedParameterJdbcTemplate jdbc, SourceItems sources) {
        var mapper = JsonMapper.builder().findAndAddModules().build();
        return new AgentPersonDataCatalog(
                jdbc,
                mapper,
                List.of(),
                mock(ReviewJobCancellation.class),
                mock(ReviewJobSettlement.class),
                mock(AgentRuns.class),
                new ReviewPersonalSources(jdbc, sources),
                products(jdbc, mapper, mock(FeedbackResultErasure.class)),
                new ReportPersonalSources(jdbc));
    }

    private static List<PersonDataSelection.RowKey> jobKeys(Integer... numbers) {
        return List.of(numbers).stream()
                .map(number -> new PersonDataSelection.RowKey(
                        Map.of("id", "00000000-0000-0000-0000-000000992" + number, "workspace_id", "992101")))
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
                mock(PersonConversationReplies.class),
                mock(FeedbackCopyLocations.class),
                new PersonBindings(
                        mock(PersonIdentityResolver.class),
                        mock(AccountMembershipWorkspaces.class),
                        mock(ItemIndexService.class),
                        List.of(),
                        mock(BoardReviewRequesters.class),
                        mock(RecordedScmWork.class)),
                mock(ScanReferenceErasure.class),
                lateFeedback,
                new StaticListableBeanFactory().getBeanProvider(SlackReplyDeletion.class),
                mock(ConversationContextLocks.class),
                mock(OwnerScope.class));
    }

    private record Selected(PersonDataContributor store, PersonDataSelection selection) {}
}
