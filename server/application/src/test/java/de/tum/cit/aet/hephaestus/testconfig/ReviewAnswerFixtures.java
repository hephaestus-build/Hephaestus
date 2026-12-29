package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.reviews.answers.Answer;
import de.tum.cit.aet.hephaestus.reviews.answers.ReviewAnswers;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowFacts;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.FailureReason;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

public final class ReviewAnswerFixtures {
    private static final JsonMapper JSON = new JsonMapper();

    private ReviewAnswerFixtures() {}

    public record PracticeAnswer(String practice, Answer.End end) {
        public PracticeAnswer forPractice(String name) {
            if (end.results() == null) return new PracticeAnswer(name, end);
            return new PracticeAnswer(name, end).withResult(((ObjectNode) result()).put("practice", name));
        }

        public JsonNode result() {
            return JSON.valueToTree(Objects.requireNonNull(end.results()).getFirst());
        }

        public PracticeAnswer withResult(JsonNode value) {
            return new PracticeAnswer(
                    practice,
                    new Answer.End(List.of(JSON.treeToValue(value, Answer.Result.class)), end.facts(), null, null));
        }
    }

    public static PracticeAnswer result(String practice, JsonNode fixture) {
        return result(practice, fixture, null);
    }

    public static PracticeAnswer result(String practice, JsonNode fixture, @Nullable Long person) {
        var outcome = fixture.path("outcome").asString();
        var result = JSON.createObjectNode()
                .put("practice", practice)
                .put("person", person == null ? null : person.toString())
                .put("outcome", outcome)
                .put("reason", fixture.path("summary").asString());
        if (outcome.equals("NOT_MET")) {
            var problems = result.putArray("problems");
            fixture.path("problems").forEach(problem -> {
                var value = problems.addObject()
                        .put("what", problem.path("summary").asString())
                        .put("why", problem.path("explanation").asString())
                        .put("severity", problem.path("severity").asString());
                value.set("evidence", evidence(problem.path("citations")));
            });
        } else {
            result.set("evidence", evidence(fixture.path("citations")));
            if (outcome.equals("COULD_NOT_DETERMINE")) {
                var questions = result.putArray("open");
                fixture.path("evidence")
                        .path("openQuestions")
                        .forEach(question -> questions
                                .addObject()
                                .put("question", question.path("openQuestion").asString())
                                .put("settledBy", question.path("wouldSettleIt").asString()));
            }
        }
        return new PracticeAnswer(
                practice,
                new Answer.End(
                        List.of(JSON.treeToValue(result, Answer.Result.class)), WorkflowFacts.empty(), null, null));
    }

    private static JsonNode evidence(JsonNode citations) {
        var values = JSON.createArrayNode();
        citations.forEach(citation -> {
            var value = values.addObject()
                    .put("path", citation.path("path").asString())
                    .put("quote", citation.path("quote").asString());
            if (citation.hasNonNull("startLine"))
                value.put("line", citation.path("startLine").asInt());
        });
        return values;
    }

    public static PracticeAnswer failure(
            AdmissionIdentity identity, String practice, ReviewStopReason stop, String... others) {
        var reason = switch (stop) {
            case LINKED_WORK_NOT_ACCESSIBLE -> FailureReason.NO_ACCESS;
            case WORKFLOW_FAILED, EXECUTION_FAILED -> FailureReason.WORKFLOW_FAILED;
            default -> throw new IllegalArgumentException(stop.name());
        };
        var step = UUID.randomUUID();
        var content = JSON.createObjectNode();
        var practices = content.putObject("asked").putArray("practices").add(practice);
        for (String other : others) practices.add(other);
        content.putObject("failure").put("message", "The practice ended before it could return an answer.");
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        """
            INSERT INTO review_step(id,workspace_id,job_id,call_key,kind,evidence_copy_id,job_attempt,run_id,
                lease_epoch,status,reason,asked_at,started_at,ended_at,content,content_bytes)
            SELECT ?,workspace_id,id,?,'WORKFLOW',evidence_copy_id,attempt,run_id,?,
                'FAILED',?,now(),now(),now(),CAST(? AS jsonb),?
            FROM review_job WHERE workspace_id=? AND id=?
            """,
                        step,
                        CanonicalDigest.sha256Hex(step.toString()),
                        ReviewRunKind.epoch(identity.attempt()),
                        reason.name(),
                        content.toString(),
                        content.toString().length(),
                        identity.workspaceId(),
                        identity.jobId());
        return new PracticeAnswer(practice, new Answer.End(null, null, step, null));
    }

    public static List<PracticeAnswer> answers(List<PracticeAnswer> results, List<PracticeAnswer> failures) {
        var all = new ArrayList<>(results);
        all.addAll(failures);
        return List.copyOf(all);
    }

    public static void save(ReviewAnswers answers, AdmissionIdentity identity, List<PracticeAnswer> values) {
        for (var value : values) answers.save(identity, value.practice(), value.end(), () -> {});
    }
}
