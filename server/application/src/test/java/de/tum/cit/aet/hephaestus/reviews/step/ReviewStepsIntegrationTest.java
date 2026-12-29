package de.tum.cit.aet.hephaestus.reviews.step;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobLifecycleService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.review.AbstractResultAdmissionIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

class ReviewStepsIntegrationTest extends AbstractResultAdmissionIntegrationTest {
    private static final JsonMapper JSON = new JsonMapper();

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private ReviewSteps journal;

    @Autowired
    private ReviewItemRepository items;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private ReviewJobRepository jobs;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ReviewJobLifecycleService lifecycle;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private TransactionTemplate transactions;

    private ReviewAdmissionData.Pending pending;

    @BeforeEach
    void setUp() {
        var scenario = data.scenario();
        pending = admissions.onCloudModel(
                admissions.pending(scenario, Instant.now(), scenario.account().getId()));
        copy();
    }

    @Test
    void shouldReuseAnAnswerOnlyOnItsCopyAcrossAttempts() {
        var root = root();
        var first = agent(root);
        assertThat(first.answer()).isNull();
        assertThat(agent(root).id()).isEqualTo(first.id());
        journal.start(fence(), first.id());
        var completion = JSON.createObjectNode().put("answer", "one").put("tokens", 12);
        var did = JSON.readTree("""
                [{"at":1,"tool":"read","on":"a.ts"},{"at":2,"tool":"grep","on":"absent","failed":true}]
                """);
        completion.set("did", did);
        var finish = new ReviewSteps.Finish(null, completion);
        var stored = Objects.requireNonNull(journal.end(fence(), first.id(), finish));
        assertThat(stored.did()).isEqualTo(did);
        assertThat(journal.end(fence(), first.id(), finish)).isEqualTo(stored);
        assertThatThrownBy(() -> end(first.id(), "one"))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));

        var old = fence();
        RuntimeJobTestData.reclaim(jdbc, job());
        assertThatThrownBy(() -> journal.begin(old, rootCall())).isInstanceOf(StaleRunException.class);
        assertThatThrownBy(() -> journal.end(old, first.id(), finish("stale"))).isInstanceOf(StaleRunException.class);
        assertThat(root()).isEqualTo(root);
        var reused = agent(root);
        assertThat(reused.id()).isEqualTo(first.id());
        assertThat(reused.answer()).isEqualTo(stored);

        journal.start(fence(), root);
        var facts = JSON.readTree("""
                {"read":[{"source":"docs.document.core","read":1,"of":2,"missed":["section"]}],
                 "agents":{"asked":1,"failed":0},"notCaptured":[]}
                """);
        var workflow = JSON.createObjectNode().putNull("answer");
        workflow.set("facts", facts);
        var answered = journal.end(fence(), root, new ReviewSteps.Finish(null, workflow));
        assertThat(Objects.requireNonNull(answered).facts()).isEqualTo(facts);
        RuntimeJobTestData.reclaim(jdbc, job());
        assertThat(journal.begin(fence(), rootCall())).isEqualTo(new ReviewSteps.Begun(root, answered));

        RuntimeJobTestData.reclaim(jdbc, job());
        copy();
        var next = agent(root());
        assertThat(next.id()).isNotEqualTo(first.id());
        assertThat(next.answer()).isNull();
    }

    @Test
    void shouldLinkAnAnswerToTheAgentThatQuotedThePlace() {
        var call = agent(root()).id();
        journal.start(fence(), call);
        var payload = JSON.readTree("""
                {"answer":{"example":{"path":"a.ts","source":"scm.pull-request.diff","line":2,
                 "endLine":2,"quote":"words","change":"added","call":"untrusted"}}}
                """);
        var answer = journal.end(
                fence(),
                call,
                new ReviewSteps.Finish(null, JSON.createObjectNode().set("answer", payload.path("answer"))));
        assertThat(Objects.requireNonNull(answer)
                        .value()
                        .path("example")
                        .path("call")
                        .asString())
                .isEqualTo(call.toString());
    }

    @Test
    void shouldCountAStoppedCallOnlyOnceAndOnlyAfterCommit() {
        root();
        long workspace = pending.review().getWorkspaceId();
        UUID jobId = pending.jobId();
        double before = stoppedWorkflows();
        transactions.executeWithoutResult(status -> {
            lifecycle.cancel(workspace, jobId);
            assertThat(stoppedWorkflows()).isEqualTo(before);
            status.setRollbackOnly();
        });
        assertThat(stoppedWorkflows()).isEqualTo(before);

        lifecycle.cancel(workspace, jobId);
        assertThat(stoppedWorkflows()).isEqualTo(before + 1);
        lifecycle.cancel(workspace, jobId);
        assertThat(stoppedWorkflows()).isEqualTo(before + 1);
    }

    private double stoppedWorkflows() {
        var counter = meters.find(PracticeMetrics.REVIEW_STEPS_ENDED)
                .tags("kind", "workflow", "status", "stopped", "reason", "interrupted")
                .counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    void shouldRefuseToReturnOrStoreAnAnswerAfterNoAi() {
        var root = root();
        var agent = agent(root);
        journal.start(fence(), agent.id());
        end(agent.id(), "a private quote");
        jdbc.update(
                "UPDATE account SET ai_choice='NO_AI', ai_choice_at=now() WHERE id=?",
                pending.scenario().account().getId());

        assertThatThrownBy(this::root).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> end(agent.id(), "another quote")).isInstanceOf(RuntimeException.class);
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject(
                                "SELECT content->>'answer' FROM review_step WHERE id=?", String.class, agent.id()))
                .as("the end of the review removes what its calls kept")
                .isNull();
    }

    @Test
    void shouldRefuseAStepOfAnotherJobInTheWorkspace() {
        var scenario = pending.scenario();
        var job = job();
        var other = admissions.pending(
                data.onOtherWork(scenario), Instant.now(), scenario.account().getId());
        var step = ReviewStepFixtures.store(
                job.getWorkspaceId(), other.jobId(), "failed", ReviewStepView.State.FAILED, """
                {"asked":{"practices":["%s"]},"failure":{"message":"The quote is absent."}}
                """.formatted(
                                scenario.practice().getSlug()));
        var owner = PostgreSQLTestContainer.ownerJdbc();
        var fence = fence();
        owner.update(
                "UPDATE review_step SET run_id=?, lease_epoch=?, job_attempt=?, evidence_copy_id=? WHERE id=?",
                fence.runId(),
                fence.epoch(),
                job.getAttempt(),
                job.getEvidenceCopyId(),
                step);
        assertThat(owner.update(
                        "UPDATE review_item SET evidence_copy_id=? WHERE workspace_id=? AND job_id=? AND state='LISTED'",
                        job.getEvidenceCopyId(),
                        job.getWorkspaceId(),
                        job.getId()))
                .isOne();
        transactions.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(job.getWorkspaceId());
            assertThat(items.linkFailure(
                            job.getWorkspaceId(),
                            job.getReviewId(),
                            scenario.practice().getId(),
                            scenario.item().getId(),
                            job.getId(),
                            fence.runId(),
                            fence.epoch(),
                            job.getAttempt(),
                            job.getEvidenceCopyId(),
                            scenario.practice().getSlug(),
                            step))
                    .isEmpty();
        });
    }

    @Test
    void shouldRecordOneFailedWorkflowWhenTheSaveResumes() {
        var step = root();
        var content = JSON.createObjectNode();
        content.putObject("failure").put("message", "The quote is absent.");
        var failure = new ReviewSteps.Finish(ReviewStepView.FailureReason.WORKFLOW_FAILED, content);
        journal.start(fence(), step);
        journal.end(fence(), step, failure);
        RuntimeJobTestData.reclaim(jdbc, job());
        assertThat(root()).isEqualTo(step);
        journal.start(fence(), step);
        journal.end(fence(), step, failure);
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForList("""
                SELECT id FROM review_step WHERE workspace_id=? AND job_id=? AND status='FAILED' AND lease_epoch=?
                """, UUID.class, job().getWorkspaceId(), pending.jobId(), fence().epoch()))
                .containsExactly(step);
    }

    @Test
    void shouldKeepBothLinkedFailuresWhenAThirdAttemptAsksAgain(@Autowired PracticeVersionService versions) {
        var scenario = pending.scenario();
        var sibling = versions.create(new PracticeVersionService.NewPractice(
                job().getWorkspaceId(),
                "second-practice",
                scenario.item().getKind(),
                DefinitionTestFixtures.definition(),
                null,
                0,
                scenario.account().getId()));
        admissions.assigned(pending, sibling);
        var step = root();
        journal.start(fence(), step);
        var content = JSON.createObjectNode();
        content.putObject("failure").put("message", "The quote is absent.");
        journal.end(fence(), step, new ReviewSteps.Finish(ReviewStepView.FailureReason.WORKFLOW_FAILED, content));
        var owner = PostgreSQLTestContainer.ownerJdbc();
        assertThat(owner.update(
                        "UPDATE review_item SET failed_step_id=?,state='WITHHELD',reason='WORKFLOW_FAILED',attempted_at=now()"
                                + " WHERE workspace_id=? AND job_id=? AND practice_id=?",
                        step,
                        job().getWorkspaceId(),
                        pending.jobId(),
                        scenario.practice().getId()))
                .isOne();

        RuntimeJobTestData.reclaim(jdbc, job());
        var next = root();
        assertThat(next).isNotEqualTo(step);
        assertThat(root()).isEqualTo(next);
        journal.start(fence(), next);
        var different = JSON.createObjectNode();
        different.putObject("failure").put("message", "The call timed out.");
        journal.end(fence(), next, new ReviewSteps.Finish(ReviewStepView.FailureReason.TIME, different));
        assertThat(owner.update("""
                UPDATE review_item SET failed_step_id=?,state='WITHHELD',reason='NOT_RUN',attempted_at=now()
                WHERE workspace_id=? AND job_id=? AND practice_id=?
                """, next, job().getWorkspaceId(), pending.jobId(), sibling.getId()))
                .isOne();
        RuntimeJobTestData.reclaim(jdbc, job());
        var third = root();
        assertThat(third).isNotIn(step, next);
        assertThat(root()).isEqualTo(third);
        assertThat(owner.queryForObject("""
                SELECT s.content->'failure'->>'message' FROM review_item i
                JOIN review_step s ON s.workspace_id=i.workspace_id AND s.id=i.failed_step_id
                WHERE i.workspace_id=? AND i.job_id=? AND s.id=? AND s.status='FAILED' AND s.reason='TIME'
                """, String.class, job().getWorkspaceId(), pending.jobId(), next))
                .isEqualTo("The call timed out.");
        assertThat(owner.queryForObject("""
                SELECT s.content->'failure'->>'message' FROM review_item i
                JOIN review_step s ON s.workspace_id=i.workspace_id AND s.id=i.failed_step_id
                WHERE i.workspace_id=? AND i.job_id=? AND s.id=? AND s.status='FAILED' AND s.reason='WORKFLOW_FAILED'
                """, String.class, job().getWorkspaceId(), pending.jobId(), step))
                .isEqualTo("The quote is absent.");
    }

    @Test
    void shouldKeepTheFullLogAcrossDuplicateWritesAndRefuseAnEdit() {
        var root = root();
        journal.log(fence(), root, JSON.readTree("[{\"at\":1,\"text\":\"one\"}]"));
        journal.log(fence(), root, JSON.readTree("[{\"at\":1,\"text\":\"one\"},{\"at\":2,\"text\":\"two\"}]"));
        journal.log(fence(), root, JSON.readTree("[{\"at\":1,\"text\":\"one\"}]"));
        assertThatThrownBy(() -> journal.log(fence(), root, JSON.readTree("[{\"at\":1,\"text\":\"different\"}]")))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject(
                                "SELECT content->'log'->1->>'text' FROM review_step WHERE id=?", String.class, root))
                .isEqualTo("two");
    }

    private void copy() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload) VALUES (?,?,?,'READY',
                  jsonb_build_object('attempt',?,'identities','[]'::jsonb,'repositories','[]'::jsonb,
                    'dependencies','COMPLETE','copy',jsonb_build_object('expiresAt',now()+interval '24 hours')))
                """, id, pending.review().getWorkspaceId(), pending.jobId(), job().getAttempt());
        jdbc.update("UPDATE review_job SET evidence_copy_id=? WHERE id=?", id, pending.jobId());
    }

    private ReviewSteps.Begin rootCall() {
        return new ReviewSteps.Begin(
                CanonicalDigest.sha256Hex("root"),
                null,
                ReviewStepKind.WORKFLOW,
                null,
                null,
                null,
                null,
                JSON.readTree("""
                        {"workflow":"review","practices":["%s"],"people":[]}
                        """.formatted(pending.scenario().practice().getSlug())));
    }

    private UUID root() {
        return journal.begin(fence(), rootCall()).id();
    }

    private ReviewSteps.Begun agent(UUID root) {
        return journal.begin(
                fence(),
                new ReviewSteps.Begin(
                        CanonicalDigest.sha256Hex("agent"),
                        root,
                        ReviewStepKind.AGENT,
                        null,
                        "Read the work",
                        ReviewStepView.Model.STRONG,
                        ReviewStepView.Effort.MEDIUM,
                        JSON.readTree("""
                                {"prompt":"read the work","parts":[]}
                                """)));
    }

    private void end(UUID call, String answer) {
        journal.end(fence(), call, finish(answer));
    }

    private static ReviewSteps.Finish finish(String answer) {
        return new ReviewSteps.Finish(null, JSON.createObjectNode().put("answer", answer));
    }

    private ReviewJob job() {
        return jobs.findById(pending.jobId()).orElseThrow();
    }

    private AgentRunFence fence() {
        return RuntimeJobTestData.fence(jdbc, job());
    }
}
