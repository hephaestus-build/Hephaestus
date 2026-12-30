package de.tum.cit.aet.hephaestus.reviews.trace;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.ExportRunner;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Current;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackHistoryQuery;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceFolderPersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.handler.RetainedFeedbackTestData;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.BoardStorageData;
import de.tum.cit.aet.hephaestus.reviews.review.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.AfterReview;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.step.PrivateFeedbackCalls;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepFixtures;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepQuery;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What staff and the reviewed person read of the steps of a review, on work that Hephaestus may really read. */
class ReviewStepsReadIntegrationTest extends BaseIntegrationTest {
    private static final String WORDS = "SENTINEL_WORDS_OF_THE_WORK";

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private MonitoredPullRequestData pulls;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private BoardStorageData boards;

    @Autowired
    private ResultRepository results;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private WebTestClient http;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private EntityManager entities;

    @Autowired
    private ExportRunner export;

    @Autowired
    private PrivateFeedbackCalls privateCalls;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private FeedbackRepository feedback;

    @Autowired
    private FeedbackCopyRepository feedbackCopies;

    private Scenario scenario;
    private String admin;

    @BeforeEach
    void setUp() {
        scenario = pulls.of(data.scenario());
        admin = ReviewIntegrationData.memberToken(scenario);
    }

    @Test
    void shouldShowTheSameRowWhenOpenedAndKeepItsAnswerOutOfTheList() {
        var review = about(scenario, ReviewAudience.OPERATIONAL);
        var read = succeeded(review, "read");
        var listed = ok(steps(review)).path("calls").path(0);
        var opened = ok(step(review, read));
        assertThat(listed.path("id").asString()).isEqualTo(read.toString());
        assertThat(listed.path("contentState").asString()).isEqualTo("KEPT");
        assertThat(listed.path("label").asString()).isEqualTo("Read the work");
        assertThat(listed.toString()).doesNotContain(WORDS);
        listed.properties()
                .forEach(field -> assertThat(opened.path(field.getKey())).isEqualTo(field.getValue()));
        assertThat(opened.path("answer").path("quote").asString()).isEqualTo(WORDS);
    }

    @Test
    void shouldGivePrivateCallWordsToTheReaderOnlyAndEraseThemWithTheirAccountData() {
        var review = about(scenario, ReviewAudience.OPERATIONAL);
        long reader = Objects.requireNonNull(scenario.account().getId());
        var colleague = data.member(workspace(scenario));
        long peer = Objects.requireNonNull(colleague.getId());
        var root = succeeded(review, "root");
        var privateCall = feedbackCall(review, reader, AfterReview.Place.PAGE, root);
        var otherCall = feedbackCall(review, peer, AfterReview.Place.PAGE, root);
        recordResultRead(privateCall, scenario);
        recordResultRead(
                otherCall, new Scenario(scenario.workspace(), colleague, scenario.practice(), scenario.item()));
        var work = feedbackCall(review, reader, AfterReview.Place.WORK, root);
        var otherWork = feedbackCall(review, peer, AfterReview.Place.WORK, root);
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.update("""
                INSERT INTO review_person(workspace_id,review_id,account_id,role)
                SELECT workspace_id,review_id,?,role FROM review_person WHERE workspace_id=? AND review_id=? AND account_id=?
                ON CONFLICT DO NOTHING
                """, peer, workspace(scenario), review.review().getId(), reader);
        owner.update("""
                INSERT INTO llm_usage_event (id,workspace_id,job_type,source_type,source_id,review_id,review_step_id,
                                             model_kind,started_at,occurred_at,pricing_state,cost_usd)
                VALUES (gen_random_uuid(),?,'REVIEW','REVIEW_JOB',?,?,?,'CHAT',now(),now(),'PRICED',0.01)
                """, workspace(scenario), review.jobId(), review.review().getId(), otherCall);
        var hidden = ok(step(review, otherCall));
        assertThat(hidden.path("contentState").asString()).isEqualTo("HIDDEN");
        assertThat(hidden.path("model").asString()).isEqualTo("STRONG");
        assertThat(hidden.path("modelCalls").asInt()).isPositive();
        assertThat(hidden.path("phase").isNull()).isTrue();
        assertThat(hidden.path("parentId").isNull()).isTrue();
        assertThat(hidden.path("key").isNull()).isTrue();
        assertNoContents(hidden);
        assertThat(ok(step(review, root)).path("modelCalls").asInt()).isZero();

        admin = "mock-jwt-member-" + peer;
        assertThat(ownCallIds(review)).containsExactlyInAnyOrder(otherCall.toString(), otherWork.toString());
        notFound(ownStep(review, privateCall));
        admin = "mock-jwt-member-" + reader;
        assertThat(ownCallIds(review)).containsExactlyInAnyOrder(privateCall.toString(), work.toString());
        assertThat(ok(ownStep(review, privateCall)).toString()).contains(WORDS);
        notFound(ownStep(review, otherCall));
        notFound(ownStep(review, otherWork));

        transactions.executeWithoutResult(status -> {
            owners.ofJob(reader);
            var export =
                    jdbc.sql("""
                            SELECT content::text FROM public.person_review_feedback_calls() WHERE id=:call
                            """).param("call", privateCall).query(String.class).single();
            assertThat(export)
                    .contains("Quote for reader " + reader)
                    .doesNotContain("Quote for reader " + peer, "Refused words");
            assertThat(jdbc.sql("SELECT id FROM public.person_review_feedback_calls() WHERE id=:call")
                            .param("call", otherCall)
                            .query(UUID.class)
                            .list())
                    .isEmpty();
            assertThat(jdbc.sql("SELECT public.erase_person_review_feedback_calls()")
                            .query(Long.class)
                            .single())
                    .isGreaterThanOrEqualTo(2);
        });
        notFound(ownStep(review, privateCall));
        var retained = ok(ownSteps(review)).path("calls").path(0);
        assertThat(retained.path("id").asString()).isEqualTo(work.toString());
        assertThat(retained.path("contentState").asString()).isEqualTo("DELETED");
        admin = "mock-jwt-member-" + peer;
        assertThat(ok(ownStep(review, otherCall)).toString()).contains(WORDS);
    }

    private List<String> ownCallIds(ReviewAdmissionData.Pending review) {
        return ok(ownSteps(review))
                .path("calls")
                .valueStream()
                .map(call -> call.path("id").asString())
                .toList();
    }

    @Test
    void shouldLeaveAPrivateCallOutOfTheExportWhileItsJobIsHeld() {
        var review = about(scenario, ReviewAudience.OPERATIONAL);
        long reader = Objects.requireNonNull(scenario.account().getId());
        long erased = Objects.requireNonNull(data.member(workspace(scenario)).getId());
        var call = feedbackCall(review, reader, AfterReview.Place.PAGE, succeeded(review, "root"));
        recordResultRead(call, scenario);
        assertThat(portableFeedbackCalls(reader).toString()).contains("Quote for reader " + reader);

        holdForErasure(erased, "review_job", review.jobId());

        assertThat(portableFeedbackCalls(reader).isEmpty()).isTrue();
        notFound(ownStep(review, call));
    }

    @Test
    void shouldLeaveAPrivateCallOutOfTheExportWhileItsEarlierFeedbackIsHeld() {
        var review = about(scenario, ReviewAudience.OPERATIONAL);
        long reader = Objects.requireNonNull(scenario.account().getId());
        long erased = Objects.requireNonNull(data.member(workspace(scenario)).getId());
        var call = feedbackCall(review, reader, AfterReview.Place.PAGE, succeeded(review, "root"));
        var source = recordResultRead(call, scenario);
        var earlier = UUID.randomUUID();
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.update("""
                INSERT INTO feedback(id,workspace_id,review_id,person_account_id,destination,state,body,delivered_at,
                  copied_identities_recorded)
                VALUES (?,?,?,?,'PRACTICE_PAGE','DELIVERED','Earlier private text',now(),true)
                """, earlier, workspace(scenario), source.review(), reader);
        owner.update("""
                INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)
                VALUES (gen_random_uuid(),?,?,?,?,0)
                """, workspace(scenario), earlier, source.result(), reader);
        owner.update("""
                UPDATE review_step SET content=jsonb_set(content,'{feedbackReader,history}',jsonb_build_array(?::text))
                WHERE workspace_id=? AND id=?
                """, earlier, workspace(scenario), call);
        assertThat(portableFeedbackCalls(reader).toString()).contains("Quote for reader " + reader);

        holdForErasure(erased, "feedback", earlier);

        assertThat(portableFeedbackCalls(reader).isEmpty()).isTrue();
        notFound(ownStep(review, call));
    }

    @Test
    void shouldEraseAPageCallThatReadsAdviceWrittenFromEarlierWorkFeedback() {
        long reader = Objects.requireNonNull(scenario.account().getId());
        long workspace = workspace(scenario);
        admin = "mock-jwt-member-" + reader;
        var review = admissions.onCloudModel(admissions.about(scenario, reader, ReviewAudience.OPERATIONAL));
        ReviewStepFixtures.workflow(context, review.jobId(), scenario.practice().getSlug());
        var source = recordedResult(scenario);
        var earlier = UUID.randomUUID();
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.update(
                """
                INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,
                    destination,state,body,delivered_at,copied_identities_recorded)
                VALUES (?,?,?,?,?,?,'ON_WORK','DELIVERED','Earlier work feedback',now(),true)
                """,
                earlier,
                workspace,
                source.review(),
                scenario.item().getId(),
                scenario.item().getKind().value(),
                reader);
        owner.update("""
                INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)
                VALUES (gen_random_uuid(),?,?,?,?,0)
                """, workspace, earlier, source.result(), reader);
        var published = feedback.findById(earlier).orElseThrow();
        feedbackCopies.saveAndFlush(
                RetainedFeedbackTestData.posted(published, FeedbackCopyKind.SUMMARY, 0, "comment-reference", null));
        assertThat(context.getBean(FeedbackHistoryQuery.class).find(workspace, earlier, reader))
                .hasValueSatisfying(history -> {
                    assertThat(history.wordsAllowed()).isTrue();
                    assertThat(history.body()).isEqualTo("Earlier work feedback");
                    assertThat(history.copyAuthorityComplete()).isTrue();
                });

        var work = AfterReview.readerId(review.review().getId(), reader, AfterReview.Place.WORK);
        var page = AfterReview.readerId(review.review().getId(), reader, AfterReview.Place.PAGE);
        var plan = json.createObjectNode();
        plan.putObject(work.toString())
                .put("person", reader)
                .put("place", "WORK")
                .putArray("history")
                .add(earlier.toString());
        var pagePlan = plan.putObject(page.toString()).put("person", reader).put("place", "PAGE");
        pagePlan.putArray("history");
        pagePlan.putArray("results").add(source.result().toString());
        owner.update("""
                UPDATE review_job SET capture=jsonb_set(coalesce(capture,'{}'::jsonb),'{feedbackReaders}',CAST(? AS jsonb))
                WHERE workspace_id=? AND id=?
                """, json.writeValueAsString(plan), workspace, review.jobId());
        ReviewStepFixtures.answeredFeedback(
                context,
                review.jobId(),
                work,
                json.createObjectNode(),
                json.createObjectNode().put("text", "Work advice"));
        var answer = json.createObjectNode().put("text", WORDS);
        var call = ReviewStepFixtures.answeredFeedback(
                context, review.jobId(), page, json.createObjectNode().put("onWork", true), answer);
        var job = context.getBean(ReviewJobRepository.class)
                .findById(review.jobId())
                .orElseThrow();
        assertThat(context.getBean(ReviewStepQuery.class)
                        .acceptedFeedbackAnswer(
                                new AdmissionIdentity(review.jobId(), workspace, job.getAttempt(), job.getRunId()),
                                page,
                                answer))
                .isTrue();
        assertThat(ok(ownStep(review, call)).toString()).contains(WORDS);
        assertThat(portableFeedbackCalls(reader).toString()).contains(WORDS);

        assertThat(owner.update("DELETE FROM feedback WHERE workspace_id=? AND id=?", workspace, earlier))
                .isOne();

        assertThat(owner.queryForObject(
                        "SELECT content::text FROM review_step WHERE workspace_id=? AND id=?",
                        String.class,
                        workspace,
                        call))
                .as("the page call that used earlier on-work advice")
                .isNull();
        notFound(ownStep(review, call));
        assertThat(portableFeedbackCalls(reader).toString()).doesNotContain(WORDS);
    }

    @Test
    void shouldHideACallFromThePageAndExportWhenItsResultLosesItsSource() {
        var review = about(scenario, ReviewAudience.OPERATIONAL);
        long reader = Objects.requireNonNull(scenario.account().getId());
        admin = "mock-jwt-member-" + reader;
        var call = feedbackCall(review, reader, AfterReview.Place.PAGE, succeeded(review, "root"));
        var source = recordResultRead(call, scenario);
        assertThat(ok(ownStep(review, call)).toString()).contains(WORDS);
        assertThat(portableFeedbackCalls(reader).toString()).contains("Quote for reader " + reader);

        PostgreSQLTestContainer.ownerJdbc().update("""
                UPDATE person_evidence_copy SET state='ERASED' WHERE workspace_id=? AND job_id=?
                """, workspace(scenario), source.job());

        assertThat(ok(ownSteps(review))
                        .path("calls")
                        .path(0)
                        .path("contentState")
                        .asString())
                .isEqualTo("HIDDEN");
        notFound(ownStep(review, call));
        assertThat(portableFeedbackCalls(reader).isEmpty()).isTrue();
    }

    @Test
    void shouldHideAndEraseTheCallThatReadAnEarlierResult() {
        var review = about(scenario, ReviewAudience.OPERATIONAL);
        long reader = Objects.requireNonNull(scenario.account().getId());
        long erased = Objects.requireNonNull(data.member(workspace(scenario)).getId());
        admin = "mock-jwt-member-" + reader;
        var root = succeeded(review, "root");
        var call = feedbackCall(review, reader, AfterReview.Place.PAGE, root);
        var otherReader = feedbackCall(review, erased, AfterReview.Place.PAGE, root);
        var work = feedbackCall(review, reader, AfterReview.Place.WORK, root);
        recordResultRead(call, scenario);
        var otherWork = pulls.another(scenario);
        var other = about(otherWork, ReviewAudience.OPERATIONAL);
        var otherCall = feedbackCall(other, reader, AfterReview.Place.PAGE, succeeded(other, "root"));
        var prior = recordResultRead(otherCall, otherWork);
        long workspace = workspace(scenario);
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.update("""
                UPDATE review_step SET content=jsonb_set(content,'{feedbackReader,earlier}',
                    jsonb_build_object(?::text, 'same-practice'))
                WHERE workspace_id=? AND id=?
                """, prior.result(), workspace, call);

        assertThat(ok(ownStep(review, call)).toString()).contains(WORDS);
        holdForErasure(erased, "result", prior.result());
        notFound(ownStep(review, call));
        assertThat(portableFeedbackCalls(reader)
                        .valueStream()
                        .map(row -> row.path("id").asString()))
                .doesNotContain(call.toString());

        long foreignWorkspace = workspace(data.scenario());
        transactions.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(foreignWorkspace);
            privateCalls.clearEarlierResults(workspace, List.of(prior.result()));
        });
        assertThat(owner.queryForList(
                        "SELECT id FROM review_step WHERE workspace_id=? AND id=? AND content IS NOT NULL",
                        UUID.class,
                        workspace,
                        call))
                .containsExactly(call);

        transactions.executeWithoutResult(status -> {
            owners.ofJob(erased);
            privateCalls.clearEarlierResults(workspace, List.of(prior.result()));
        });
        assertThat(owner.queryForList(
                        "SELECT id FROM review_step WHERE workspace_id=? AND id IN (?,?,?,?) AND content IS NOT NULL",
                        UUID.class,
                        workspace,
                        call,
                        otherCall,
                        otherReader,
                        work))
                .containsExactlyInAnyOrder(otherCall, otherReader, work);
    }

    @Test
    void shouldKeepACallReadableWhenANewerReviewReplacesItsResult() {
        var review = about(scenario, ReviewAudience.OPERATIONAL);
        long reader = Objects.requireNonNull(scenario.account().getId());
        admin = "mock-jwt-member-" + reader;
        var call = feedbackCall(review, reader, AfterReview.Place.PAGE, succeeded(review, "root"));
        var source = recordResultRead(call, scenario);
        assertThat(ok(ownStep(review, call)).toString()).contains(WORDS);

        PostgreSQLTestContainer.ownerJdbc().update("""
                UPDATE result SET ended_at=clock_timestamp(),end_reason='REPLACED'
                WHERE workspace_id=? AND id=?
                """, workspace(scenario), source.result());
        data.operationalResult(scenario, ResultOutcome.MET, Instant.now());

        assertThat(ok(ownSteps(review))
                        .path("calls")
                        .path(0)
                        .path("contentState")
                        .asString())
                .isEqualTo("KEPT");
        assertThat(ok(ownStep(review, call)).toString()).contains(WORDS);
        assertThat(portableFeedbackCalls(reader).toString()).contains("Quote for reader " + reader);
    }

    private record ReadResult(UUID result, UUID review, UUID job) {}

    private ReadResult recordResultRead(UUID call, Scenario of) {
        var source = recordedResult(of);
        PostgreSQLTestContainer.ownerJdbc().update("""
                UPDATE review_step SET content=jsonb_set(content,'{feedbackReader,results}',jsonb_build_array(?::text))
                WHERE workspace_id=? AND id=?
                """, source.result(), workspace(of), call);
        return source;
    }

    private ReadResult recordedResult(Scenario of) {
        var result = data.operationalResult(of, ResultOutcome.NOT_MET, Instant.now());
        var job = data.job(result, null, 0);
        long workspace = workspace(of);
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.update("""
                UPDATE review_item SET job_id=? WHERE workspace_id=? AND review_id=? AND item_id=?
                """, job, workspace, result.getReviewId(), result.getItemId());
        ReviewStepFixtures.copied(workspace, job, "[]", "[]");
        return new ReadResult(result.getId(), result.getReviewId(), job);
    }

    private void holdForErasure(long erased, String store, UUID id) {
        var request = new PersonDataRequest();
        request.setScopeJson(json.writeValueAsString(new PersonScope(erased, List.of(), List.of())));
        var selected = new PersonDataSelection(List.of(new PersonDataSelection.RowKey(
                Map.of("id", id.toString(), "workspace_id", Long.toString(workspace(scenario))))));
        request.setSelectionsJson(json.writeValueAsString(Map.of(store, selected)));
        request.startErasure(null);
        transactions.executeWithoutResult(status -> entities.persist(request));
    }

    private JsonNode portableFeedbackCalls(long reader) {
        return Objects.requireNonNull(transactions.execute(status -> {
            owners.ofJob(reader);
            return export.render(new Current(reader), null).path("feedbackCalls");
        }));
    }

    private static UUID feedbackCall(
            ReviewAdmissionData.Pending review, long reader, AfterReview.Place place, UUID root) {
        return feedbackCall(review, reader, place, root, ReviewStepView.State.SUCCEEDED);
    }

    private static UUID feedbackCall(
            ReviewAdmissionData.Pending review,
            long reader,
            AfterReview.Place place,
            UUID root,
            ReviewStepView.State state) {
        var id = AfterReview.readerId(review.review().getId(), reader, place);
        var privateAccount = place == AfterReview.Place.PAGE ? reader : null;
        var answer = place == AfterReview.Place.PAGE ? "{\"text\":\"%s\"}".formatted(WORDS) : "{\"nothing\":true}";
        var outcome = state == ReviewStepView.State.SUCCEEDED ? "\"answer\":" + answer + "," : "";
        var content = """
                {"label":"%s","feedbackReader":{"person":%s,"place":"%s","history":[]},%s
                 "asked":{"data":{"results":[{"reason":"Quote for reader %s"}],"said":[]}},
                 "refused":[{"answer":"Refused words"}],"refusedAnswers":1}
                """.formatted(WORDS, reader, place, outcome, reader);
        var call = store(review, id.toString(), state, content);
        PostgreSQLTestContainer.ownerJdbc()
                .update("""
                UPDATE review_step s SET kind='AGENT', model='STRONG', reader_id=?, reader_key=?,
                    parent_id=p.id, evidence_copy_id=p.evidence_copy_id, phase=?
                FROM review_step p WHERE s.workspace_id=? AND s.id=? AND p.workspace_id=s.workspace_id AND p.id=?
                """, privateAccount, id, WORDS, workspace(review.scenario()), call, root);
        return call;
    }

    @Test
    void shouldClearTheCallsThatReadDeletedFeedback() {
        var review = about(scenario, ReviewAudience.OPERATIONAL);
        long reader = Objects.requireNonNull(scenario.account().getId());
        long peer = Objects.requireNonNull(data.member(workspace(scenario)).getId());
        long colleague = Objects.requireNonNull(data.member(workspace(scenario)).getId());
        var root = succeeded(review, "read");
        var affected = feedbackCall(review, peer, AfterReview.Place.PAGE, root);
        var unaffected = feedbackCall(review, reader, AfterReview.Place.PAGE, root);
        var third = feedbackCall(review, colleague, AfterReview.Place.PAGE, root);
        var owner = PostgreSQLTestContainer.ownerJdbc();
        var deleted = UUID.randomUUID();
        owner.update("""
                INSERT INTO feedback(id,workspace_id,review_id,person_account_id,destination,state,body)
                VALUES (?,?,?,?,'PRACTICE_PAGE','READY','Earlier private text')
                """, deleted, workspace(scenario), review.review().getId(), peer);
        owner.update("""
                UPDATE review_step SET content=jsonb_set(content,'{feedbackReader,history}',jsonb_build_array(?::text))
                WHERE workspace_id=? AND id=?
                """, deleted, workspace(scenario), affected);

        transactions.executeWithoutResult(status -> {
            owners.ofJob(peer);
            assertThat(jdbc.sql("DELETE FROM feedback WHERE workspace_id=:workspace AND id=:feedback")
                            .param("workspace", workspace(scenario))
                            .param("feedback", deleted)
                            .update())
                    .isEqualTo(1);
        });
        assertThat(ok(step(review, affected)).path("contentState").asString()).isEqualTo("DELETED");
        assertThat(ok(step(review, unaffected)).path("contentState").asString()).isEqualTo("HIDDEN");
        assertThat(ok(step(review, third)).path("contentState").asString()).isEqualTo("HIDDEN");
    }

    @Test
    void shouldEraseOnePersonsFeedbackDuringTheirOpenCallOnTheSameWork() {
        long workspace = workspace(scenario);
        long owner = Objects.requireNonNull(scenario.account().getId());
        long removed = Objects.requireNonNull(data.member(workspace).getId());
        long other = Objects.requireNonNull(data.member(workspace).getId());
        var database = PostgreSQLTestContainer.ownerJdbc();
        var calls = List.of(owner, removed, other).stream()
                .map(person -> {
                    var review = admissions.about(scenario, person, ReviewAudience.OPERATIONAL);
                    ReviewStepFixtures.copied(workspace, review.jobId(), "[]", "[]");
                    database.update("""
                        INSERT INTO feedback(id,workspace_id,review_id,person_account_id,destination,state,body)
                        VALUES (gen_random_uuid(),?,?,?,'PRACTICE_PAGE','READY','Feedback for this person')
                        """, workspace, review.review().getId(), person);
                    return feedbackCall(
                            review,
                            person,
                            AfterReview.Place.PAGE,
                            succeeded(review, "read"),
                            person == removed ? ReviewStepView.State.RUNNING : ReviewStepView.State.SUCCEEDED);
                })
                .toList();

        personData.eraseForAccount(removed);

        assertThat(database.queryForList(
                        """
                SELECT f.person_account_id FROM feedback f JOIN review r ON (r.workspace_id,r.id)=(f.workspace_id,f.review_id)
                WHERE r.workspace_id=? AND r.item_id=?
                """, Long.class, workspace, scenario.item().getId()))
                .containsExactlyInAnyOrder(owner, other);
        var remaining = database.query(
                """
                SELECT id,content IS NOT NULL AS kept FROM review_step WHERE workspace_id=? AND id=ANY(?)
                """,
                (row, index) -> {
                    assertThat(row.getBoolean("kept")).isTrue();
                    return row.getObject("id", UUID.class);
                },
                workspace,
                new SqlArrayValue("uuid", calls.toArray()));
        assertThat(remaining).containsExactlyInAnyOrder(calls.getFirst(), calls.getLast());
    }

    @Test
    void shouldFindReadHistoryWhenDeletingManyPieces() {
        var review = about(scenario, ReviewAudience.OPERATIONAL);
        long reader = Objects.requireNonNull(scenario.account().getId());
        long peer = Objects.requireNonNull(data.member(workspace(scenario)).getId());
        var root = succeeded(review, "load-shape");
        var owner = PostgreSQLTestContainer.ownerJdbc();
        var reviewId = review.review().getId();
        long workspace = workspace(scenario);
        var feedback = owner.queryForList("""
                INSERT INTO feedback(id,workspace_id,review_id,person_account_id,destination,state,body)
                SELECT gen_random_uuid(),?,?,?,'PRACTICE_PAGE','READY','Earlier private text'
                FROM generate_series(1,500) RETURNING id
                """, UUID.class, workspace, reviewId, reader);
        owner.update("""
                WITH earlier AS (
                    SELECT id, row_number() OVER (ORDER BY id) AS n FROM feedback WHERE workspace_id=? AND id=ANY(?)
                )
                INSERT INTO review_step(id,workspace_id,job_id,call_key,kind,model,evidence_copy_id,job_attempt,
                    run_id,lease_epoch,status,asked_at,started_at,ended_at,content,content_bytes,reader_id,reader_key)
                SELECT gen_random_uuid(),s.workspace_id,s.job_id,lpad(to_hex(c.n),64,'0'),'AGENT','STRONG',
                    s.evidence_copy_id,s.job_attempt,s.run_id,s.lease_epoch,'SUCCEEDED',now(),now(),now(),
                    jsonb_build_object('feedbackReader',jsonb_build_object(
                        'person',?::bigint,'place','PAGE','history',jsonb_build_array(f.id::text))),
                    128,?,gen_random_uuid()
                FROM generate_series(1,10000) c(n)
                JOIN earlier f ON f.n=(c.n-1)/20+1
                JOIN review_step s ON s.workspace_id=? AND s.id=?
                """, workspace, new SqlArrayValue("uuid", feedback.toArray()), peer, peer, workspace, root);

        owner.execute("ANALYZE review_step");
        var historyPlan = owner.queryForList("""
                EXPLAIN (ANALYZE, BUFFERS) SELECT id FROM review_step
                WHERE workspace_id=? AND reader_key IS NOT NULL AND content IS NOT NULL
                  AND content->'feedbackReader'->'history' @> jsonb_build_array(?::text)
                """, String.class, workspace, feedback.getFirst());
        transactions.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(workspace);
            var deletion = jdbc.sql("""
                            EXPLAIN (ANALYZE, BUFFERS) DELETE FROM feedback
                            WHERE workspace_id=:workspace AND id=ANY(:ids)
                            """)
                    .param("workspace", workspace)
                    .param("ids", new SqlArrayValue("uuid", feedback.toArray()))
                    .query(String.class)
                    .list();
            LoggerFactory.getLogger(ReviewStepsReadIntegrationTest.class)
                    .atInfo()
                    .addKeyValue("historyPlan", String.join("\n", historyPlan))
                    .addKeyValue("deletePlan", String.join("\n", deletion))
                    .log("Measured private call erasure");
        });
        assertThat(owner.queryForObject("""
                SELECT count(*) FROM review_step
                WHERE workspace_id=? AND job_id=? AND reader_id=? AND content IS NULL
                """, Long.class, workspace, review.jobId(), peer))
                .isEqualTo(10_000L);
    }

    @Test
    void shouldShowASharedAgentsCostAtItsWorkflowOnce() {
        var review = about(scenario, ReviewAudience.OPERATIONAL);
        var workflow = store(review, "workflow", ReviewStepView.State.SUCCEEDED, """
                {"asked":{"workflow":"review-work","practices":["first","second"],"people":[]},"answer":[]}
                """);
        var agent = succeeded(review, "agent");
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.update("""
                UPDATE review_step a SET kind='AGENT',model='STRONG',parent_id=w.id,evidence_copy_id=w.evidence_copy_id
                FROM review_step w WHERE a.workspace_id=w.workspace_id AND a.id=? AND w.id=?
                """, agent, workflow);
        owner.update("""
                INSERT INTO llm_usage_event (id,workspace_id,job_type,source_type,source_id,review_id,review_step_id,
                                             model_kind,started_at,occurred_at,pricing_state,cost_usd)
                VALUES (gen_random_uuid(),?,'REVIEW','REVIEW_JOB',?,?,?,'CHAT',now(),now(),'PRICED',0.01)
                """, workspace(scenario), review.jobId(), review.review().getId(), agent);

        var opened = ok(step(review, workflow));
        assertThat(new BigDecimal(opened.path("cost").path("costUsd").asString()))
                .isEqualByComparingTo("0.01");
        assertThat(opened.path("practiceSlugs").valueStream().map(JsonNode::asString))
                .containsExactly("first", "second");
        var child = ok(step(review, agent));
        assertThat(child.path("cost").isNull()).isTrue();
        assertThat(child.path("practiceSlugs")).isEqualTo(opened.path("practiceSlugs"));
    }

    @Test
    void shouldHideTheEvidenceLinkWhenItsCallContentIsGone() {
        var review = about(scenario, ReviewAudience.OPERATIONAL);
        var origin = succeeded(review, "read");
        var visible = succeeded(review, "visible");
        var owner = PostgreSQLTestContainer.ownerJdbc();
        var place = """
                {"source":"scm.pull-request.diff","path":"example.ts","line":2,"endLine":2,
                 "change":"added","quote":"private words","call":"%s"}
                """.formatted(origin);
        var answer = "{\"answer\":" + place + ",\"places\":[" + place + "]}";
        owner.update("""
                UPDATE review_step s SET evidence_copy_id=other.evidence_copy_id,content=CAST(? AS jsonb)
                FROM review_step other WHERE s.id=? AND other.id=?
                """, answer, visible, origin);
        assertThat(ok(step(review, visible)).path("answer").path("call").asString())
                .isEqualTo(origin.toString());

        owner.update("UPDATE review_step SET content=NULL WHERE workspace_id=? AND id=?", workspace(scenario), origin);
        var opened = ok(step(review, visible));
        assertThat(opened.path("answer").has("call")).isFalse();
        assertThat(opened.path("places").path(0).has("call")).isFalse();
    }

    @Test
    void shouldKeepTheStepLinkAfterItsContentsAreDeleted() {
        var review = about(scenario, ReviewAudience.OPERATIONAL);
        var step = linkFailure(review);
        var failures = failures(review);
        assertThat(failures.path("total").asLong()).isOne();
        var shown = failures.path("steps").path(0);
        assertThat(shown.path("id").asString()).isEqualTo(step.toString());
        assertThat(shown.path("itemCount").asLong()).isOne();
        assertThat(shown.path("message").asString()).isEqualTo(WORDS);
        assertThat(shown.path("at").asString()).isEqualTo("workflow.ts:4:7");

        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.update("""
                UPDATE review_step SET asked_at=now()-interval '16 days', started_at=now()-interval '15 days'
                WHERE workspace_id=? AND id=?
                """, workspace(scenario), step);
        owner.queryForObject("SELECT public.expire_review_steps(now()-interval '14 days', 100)", Long.class);
        var cleared = failures(review).path("steps").path(0);
        assertThat(cleared.path("id").asString()).isEqualTo(step.toString());
        assertThat(cleared.path("reason").asString()).isEqualTo("MODEL_FAILED");
        assertThat(cleared.path("contentState").asString()).isEqualTo("DELETED");
        assertThat(cleared.has("message")).isFalse();
        assertThat(cleared.has("at")).isFalse();
        var store = context.getBean(EvidenceFolderPersonDataCatalog.class).contributors().stream()
                .filter(contributor -> contributor.store().equals("review_step"))
                .findFirst()
                .orElseThrow();
        var selection = new PersonDataSelection(List.of(new PersonDataSelection.RowKey(
                Map.of("job_id", review.jobId().toString(), "workspace_id", Long.toString(workspace(scenario))))));
        transactions.executeWithoutResult(status -> {
            long account = Objects.requireNonNull(scenario.account().getId());
            owners.ofJob(account);
            assertThat(store.erase(selection, new PersonScope(account, List.of(), List.of())))
                    .isOne();
        });
        assertThat(failures(review).isMissingNode()).isTrue();
        assertThat(jdbc.sql(
                                "SELECT failed_step_id IS NULL FROM review_item WHERE workspace_id=:ws AND review_id=:review")
                        .param("ws", workspace(scenario))
                        .param("review", review.review().getId())
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }

    @Test
    void shouldClearTheLinkWhenTheJobGoes() {
        var review = about(scenario, ReviewAudience.OPERATIONAL);
        linkFailure(review);
        var owner = PostgreSQLTestContainer.ownerJdbc();
        assertThat(RuntimeJobTestData.updateJobs(owner, """
                UPDATE review_job SET status='COMPLETED', processing_status='DONE', completed_at=now()-interval '2 days'
                WHERE workspace_id=? AND id=?
                """, workspace(scenario), review.jobId()))
                .containsExactly(review.jobId());
        var run = owner.queryForObject("SELECT run_id FROM review_job WHERE id=?", UUID.class, review.jobId());
        transactions.executeWithoutResult(status -> {
            status.setRollbackOnly();
            owners.ofWorkspaceJob(workspace(scenario));
            assertThat(context.getBean(ReviewJobRepository.class)
                            .deleteUnreferencedTerminalRowsOlderThan(
                                    Instant.now().minusSeconds(86400), 500))
                    .extracting(ReviewJobRepository.DeletedJob::getRunId)
                    .contains(run);
            assertThat(jdbc.sql("""
                    SELECT failed_step_id IS NULL AND job_id IS NULL FROM review_item
                    WHERE workspace_id=:ws AND review_id=:review
                    """)
                            .param("ws", workspace(scenario))
                            .param("review", review.review().getId())
                            .query(Boolean.class)
                            .single())
                    .isTrue();
        });
    }

    private UUID linkFailure(ReviewAdmissionData.Pending review) {
        var step = store(review, "failed", ReviewStepView.State.FAILED, """
                {"failure":{"message":"%s","at":"workflow.ts:4:7"}}
                """.formatted(WORDS));
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .update(
                                """
                UPDATE review_item SET failed_step_id=?,state='WITHHELD',reason='MODEL_UNAVAILABLE',attempted_at=now()
                WHERE workspace_id=? AND review_id=?
                """,
                                step,
                                workspace(review.scenario()),
                                review.review().getId()))
                .isOne();
        return step;
    }

    private JsonNode failures(ReviewAdmissionData.Pending review) {
        return ok("/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/reviews/"
                        + review.review().getId())
                .path("practices")
                .path(0)
                .path("failures");
    }

    @Test
    void shouldShowNobodyTheStepsOfAPersonalReview() {
        var review = about(scenario, ReviewAudience.PERSONAL);
        var read = succeeded(review, "read");

        assertThat(ok(steps(review)).path("contentState").asString()).isEqualTo("HIDDEN");
        assertThat(ok(steps(review)).path("calls").isEmpty()).isTrue();
        notFound(step(review, read));
        linkFailure(review);
        assertThat(failures(review).isMissingNode()).isTrue();
    }

    @Test
    void shouldStillSayWhyAPersonalReviewFailed() {
        var review = about(scenario, ReviewAudience.PERSONAL);
        jdbc.sql("UPDATE review SET status='FAILED',stop_reason='PROVIDER_UNAVAILABLE',completed_at=now() WHERE id=:id")
                .param("id", review.review().getId())
                .update();

        var read = ok("/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/reviews/"
                + review.review().getId());

        assertThat(read.path("status").asString()).isEqualTo("FAILED");
        assertThat(read.path("stopReason").asString()).isEqualTo("PROVIDER_UNAVAILABLE");
    }

    @Test
    void shouldNotKnowTheStepsOfTheReviewOfAnotherPersonOrWorkspace() {
        var person = data.member(workspace(scenario));
        var review = admissions.about(scenario, person.getId(), ReviewAudience.PERSONAL);
        succeeded(review, "read");
        var foreign = about(data.scenario(), ReviewAudience.PERSONAL);

        notFound(ownSteps(review));
        notFound(ownSteps(foreign));
        admin = "mock-jwt-member-" + data.member(workspace(scenario)).getId();
        notFound(ownSteps(review));

        admin = "mock-jwt-member-" + person.getId();
        ok(ownSteps(review));
        notFound(ownSteps(review).replaceAll("itemId=.*", "itemId=1"));
        jdbc.sql("UPDATE membership SET left_at=now() WHERE account_id=:person")
                .param("person", person.getId())
                .update();
        String page = "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/items/"
                + scenario.item().getId() + "/own-trace?reviewId="
                + review.review().getId();
        var refused = get(page).expectBody(Void.class).returnResult().getStatus();
        assertThat(refused.is4xxClientError()).isTrue();
        get(ownSteps(review)).expectStatus().isEqualTo(refused).expectBody(Void.class);
    }

    @Test
    void shouldNotOpenTheContentsOnceTheWorkMayNotBeRead() {
        var review = about(scenario, ReviewAudience.OPERATIONAL);
        var read = succeeded(review, "read");
        var failed = linkFailure(review);
        assertThat(ok(step(review, read)).toString()).contains(WORDS);
        assertThat(ok(step(review, failed)).toString()).contains(WORDS);

        jdbc.sql("DELETE FROM repository_to_monitor WHERE workspace_id=:workspace")
                .param("workspace", scenario.workspace().getId())
                .update();

        assertThat(row(ok(steps(review)).path("calls").path(0))).isEqualTo(read + " SUCCEEDED null HIDDEN");
        assertNoContents(ok(step(review, read)));
        assertNoContents(ok(step(review, failed)));
        var hidden = failures(review).path("steps").path(0);
        assertThat(hidden.path("contentState").asString()).isEqualTo("HIDDEN");
        assertThat(hidden.has("message")).isFalse();
        assertThat(hidden.has("at")).isFalse();
    }

    @Test
    void shouldKeepTheContentsOfOnlyTheJobWhoseCopyNamesACoAuthorWithoutAi(@Autowired PracticeVersionService versions) {
        var review = about(scenario, ReviewAudience.OPERATIONAL);
        var sibling = versions.create(new PracticeVersionService.NewPractice(
                workspace(scenario),
                "second-practice",
                scenario.item().getKind(),
                DefinitionTestFixtures.definition(),
                null,
                0,
                scenario.account().getId()));
        admissions.assigned(review, sibling);
        var coAuthor = data.member(workspace(scenario));
        long provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .map(IdentityProvider::getId)
                .orElseThrow();
        var identity = new Identity();
        identity.setAccount(coAuthor);
        identity.setProviderId(provider);
        identity.setProviderUserKey("co-author-" + coAuthor.getId());
        identities.saveAndFlush(identity);
        var alone = review.jobId();
        var together = data.job(
                workspace(scenario),
                new ReviewAssignmentId(
                        review.review().getId(),
                        sibling.getId(),
                        scenario.item().getId()));
        ReviewStepFixtures.copied(workspace(scenario), together, """
                [{"providerType":"GITHUB","providerOrigin":"https://github.com","subject":"%s","madeChange":true}]
                """.formatted(identity.getProviderUserKey()), "[]");
        String content = """
                {"failure":{"message":"%s","at":"workflow.ts:4:7"}}
                """.formatted(WORDS);
        var first = ReviewStepFixtures.store(workspace(scenario), alone, "read", ReviewStepView.State.FAILED, content);
        var second =
                ReviewStepFixtures.store(workspace(scenario), together, "read", ReviewStepView.State.FAILED, content);
        var owner = PostgreSQLTestContainer.ownerJdbc();
        assertThat(owner.update(
                        """
            UPDATE review_item SET state='WITHHELD',reason='MODEL_UNAVAILABLE',attempted_at=now(),
              job_id=CASE WHEN practice_id=? THEN ? ELSE ? END,
              failed_step_id=CASE WHEN practice_id=? THEN ? ELSE ? END
            WHERE workspace_id=? AND review_id=?
            """,
                        sibling.getId(),
                        together,
                        alone,
                        sibling.getId(),
                        second,
                        first,
                        workspace(scenario),
                        review.review().getId()))
                .isEqualTo(2);
        String steps = steps(review);
        assertThat(ok(steps).path("calls").valueStream().map(ReviewStepsReadIntegrationTest::row))
                .containsExactly(first + " FAILED MODEL_FAILED KEPT", second + " FAILED MODEL_FAILED KEPT");

        jdbc.sql("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=:id")
                .param("id", coAuthor.getId())
                .update();

        assertThat(ok(steps).path("calls").valueStream().map(ReviewStepsReadIntegrationTest::row))
                .containsExactly(first + " FAILED MODEL_FAILED KEPT", second + " FAILED MODEL_FAILED HIDDEN");
        assertThat(ok(steps + "/" + first).toString()).contains(WORDS);
        assertNoContents(ok(steps + "/" + second));
        var details = ok("/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/reviews/"
                + review.review().getId());
        var failed = details.path("practices")
                .valueStream()
                .map(practice -> practice.at("/failures/steps/0"))
                .toList();
        assertThat(failed).hasSize(2);
        assertThat(failed.getFirst().path("id").asString()).isEqualTo(first.toString());
        assertThat(failed.getFirst().path("message").asString()).isEqualTo(WORDS);
        assertThat(failed.getLast().path("id").asString()).isEqualTo(second.toString());
        assertThat(failed.getLast().path("contentState").asString()).isEqualTo("HIDDEN");
        assertThat(failed.getLast().has("message")).isFalse();
        assertThat(failed.getLast().has("at")).isFalse();

        assertThat(owner.queryForObject(
                        "SELECT public.erase_review_steps(?, ARRAY[?])", Long.class, workspace(scenario), together))
                .isOne();
        var after = ok("/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/reviews/"
                + review.review().getId());
        assertThat(after.at("/practices/0/failures/steps/0/id").asString()).isEqualTo(first.toString());
        assertThat(after.at("/practices/1/failures").isMissingNode()).isTrue();
    }

    @Test
    void shouldShowNoStepsOfABoardReviewToStaff() {
        var board = boards.review(
                scenario, Objects.requireNonNull(scenario.account().getId()), WORDS, Instant.now());
        var result = results.findByIdAndWorkspaceId(board.resultId(), workspace(scenario))
                .orElseThrow();
        var read = ReviewStepFixtures.store(
                workspace(scenario), data.job(result), "read", ReviewStepView.State.SUCCEEDED, null);
        String steps = steps(result.getReviewId());
        assertThat(ok(steps).path("contentState").asString()).isEqualTo("HIDDEN");
        assertThat(ok(steps).path("calls").isEmpty()).isTrue();
        notFound(steps + "/" + read);
    }

    @Test
    void shouldNotKnowAStepOfAnotherReviewOrWorkspaceOrOfTheTestOfAnotherAdmin() {
        var mine = about(scenario, ReviewAudience.OPERATIONAL);
        var own = succeeded(mine, "read");
        var other = about(data.onOtherWork(scenario), ReviewAudience.OPERATIONAL);
        var foreign = about(data.scenario(), ReviewAudience.OPERATIONAL);
        var trial = admissions.pending(scenario, Instant.now(), null, "trial-version", ReviewOrigin.TRIAL);
        var tried = succeeded(trial, "read");
        ok(step(mine, own));
        ok(step(trial, tried));
        jdbc.sql("UPDATE review SET requested_by_id=:other WHERE id=:review")
                .param("other", data.member(workspace(scenario)).getId())
                .param("review", trial.review().getId())
                .update();

        notFound(step(other, own));
        notFound(steps(foreign));
        notFound(step(foreign, succeeded(foreign, "read")));
        notFound(steps(trial));
        notFound(step(trial, tried));
    }

    @Test
    void shouldRefuseAMemberAndAnInstanceAdminWithoutAnOwnAdminMembership() {
        var review = about(scenario, ReviewAudience.OPERATIONAL);
        var read = succeeded(review, "read");
        var member = data.member(workspace(scenario)).getId();

        linkFailure(review);
        for (String token : List.of("mock-jwt-member-" + member, "mock-jwt-admin-" + member)) {
            admin = token;
            get(steps(review)).expectStatus().isForbidden().expectBody(Void.class);
            get(step(review, read)).expectStatus().isForbidden().expectBody(Void.class);
        }
        assertThat(failures(review).isMissingNode()).isTrue();
    }

    private ReviewAdmissionData.Pending about(Scenario of, ReviewAudience audience) {
        var review = admissions.about(of, of.account().getId(), audience);
        ReviewStepFixtures.copied(workspace(of), review.jobId(), "[]", "[]");
        return review;
    }

    private static UUID succeeded(ReviewAdmissionData.Pending review, String path) {
        return store(
                review,
                path,
                ReviewStepView.State.SUCCEEDED,
                "{\"label\":\"Read the work\",\"answer\":{\"quote\":\"%s\"}}".formatted(WORDS));
    }

    private static UUID store(
            ReviewAdmissionData.Pending review, String path, ReviewStepView.State status, @Nullable String content) {
        return ReviewStepFixtures.store(workspace(review.scenario()), review.jobId(), path, status, content);
    }

    private static long workspace(Scenario of) {
        return Objects.requireNonNull(of.workspace().getId());
    }

    private static String row(JsonNode step) {
        return String.join(
                " ",
                step.path("id").asString(),
                step.path("state").asString(),
                step.path("failureReason").asString("null"),
                step.path("contentState").asString());
    }

    private static void assertNoContents(JsonNode one) {
        for (String field : List.of("label", "answer", "failure"))
            assertThat(one.path(field).isNull()).as(field).isTrue();
        assertThat(one.toString()).doesNotContain(WORDS);
    }

    private String steps(ReviewAdmissionData.Pending review) {
        return steps(review.review().getId());
    }

    private String ownSteps(ReviewAdmissionData.Pending review) {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/my-reviews/"
                + review.review().getId() + "/calls?itemId="
                + review.scenario().item().getId();
    }

    private String ownStep(ReviewAdmissionData.Pending review, UUID call) {
        return ownSteps(review).replace("/calls?", "/calls/" + call + "?");
    }

    private String steps(UUID review) {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/reviews/" + review + "/calls";
    }

    private String step(ReviewAdmissionData.Pending review, UUID id) {
        return steps(review) + "/" + id;
    }

    private WebTestClient.ResponseSpec get(String path) {
        return http.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth(admin))
                .exchange();
    }

    private void notFound(String path) {
        get(path).expectStatus().isNotFound().expectBody(Void.class);
    }

    private JsonNode ok(String path) {
        return json.readTree(Objects.requireNonNull(get(path)
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody()));
    }
}
