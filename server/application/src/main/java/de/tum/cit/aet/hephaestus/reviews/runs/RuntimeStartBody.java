package de.tum.cit.aet.hephaestus.reviews.runs;

import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.object;
import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.require;
import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.text;

import de.tum.cit.aet.hephaestus.context.evidence.EvidenceWriters;
import de.tum.cit.aet.hephaestus.learning.version.RuntimePackages;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** What the runtime gets to start a run: its cause, its pinned versions and what each target checks. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class RuntimeStartBody {
    private final RuntimePackages packages;
    private final RunSections sections;
    private final KnownWork known;
    private final RunQuestions questions;
    private final EvidenceWriters writers;
    private final JsonMapper json;

    static ObjectNode cause(Review review) {
        var cause = review.cause();
        // The time of the cause orders the reviews: when the event occurred, or when somebody asked.
        return object().put("source", cause.source().wire())
                .put("id", cause.id())
                .put("at", review.getOrderedAt().toString())
                .put("root", cause.first());
    }

    JsonNode of(RunAuthority.Locked held, JsonNode pin) {
        var review = held.review();
        var run = held.run();
        var version = run.getVersion();
        var published = packages.published(review.getWorkspaceId(), Long.parseLong(text(version, "id")))
                .orElseThrow();
        require(published.version().equals(version), "stale");
        var body = object().put("review", review.getId().toString())
                .put("run", run.getRunId().toString());
        body.set("cause", cause(review));
        if (review.getQuestion() != null) {
            var question = body.putObject("question").put("words", review.getQuestion());
            var sources = review.getQuestionSources();
            question.set("sources", sources == null ? json.createArrayNode() : sources);
        }
        body.set("version", version);
        body.set("dependencies", run.getDependencies());
        body.set("pin", pin);
        body.putObject("roles")
                .put("id", run.getRunId().toString())
                .put("digest", RuntimeProtocol.digest(published.content().required("roles")));
        if (review.getKind() == ReviewKind.TRIAL) {
            body.put("mode", "trial");
            var spec = review.getChecks().path("experiment");
            var mode = spec.path("mode").asString("full");
            var trial = body.putObject("trial").put("mode", mode);
            trial.set("version", version);
            if (spec.hasNonNull("conversationId")) body.set("session", spec.path("conversationId"));
            if (mode.equals("full") || mode.equals("probe")) {
                trial.set("pin", pin);
                if (mode.equals("probe")) {
                    var probe = spec.required("probe");
                    for (var field : List.of("source", "roles", "nodes")) trial.set(field, probe.required(field));
                } else if (review.getSavedCaseId() != null)
                    trial.put("caseId", String.valueOf(review.getSavedCaseId()));
            } else {
                for (var field : List.of("sourceRun", "path", "originalOutput")) trial.set(field, spec.required(field));
            }
        } else body.put("mode", "official");
        if (questions.add(held, pin, body)) return body;
        var list = body.putArray("targets");
        var wires = new HashMap<UUID, ObjectNode>();
        for (var target : held.targets()) {
            var assignment = held.assignment(target);
            var practice = assignment.practice();
            var wire = list.addObject().put("id", target.getId().toString());
            wires.put(target.getId(), wire);
            var about = wire.putObject("about");
            if (target.getPerson() == null) about.put("kind", "work");
            else
                about.put("kind", "account")
                        .put("id", String.valueOf(target.getPerson()))
                        .put("role", Objects.requireNonNull(practice.about()).name());
            var definition = wire.putObject("practice");
            var extensions = practice.definition().reads().extensions();
            if (extensions != null) definition.set("extensions", json.valueToTree(extensions));
            definition
                    .put("key", assignment.practiceSlug())
                    .put("version", Long.toString(target.getPracticeVersionId()))
                    .put("name", practice.name())
                    .put("text", practice.criteria())
                    .put("whatCountsHere", String.join("\n", practice.limits()))
                    .set("required", json.valueToTree(sections.required(practice)));
            // A test compares versions on one pin, so nothing from before may change its answer.
            if (review.getKind() == ReviewKind.TRIAL) wire.putArray("problems");
        }
        if (review.getKind() != ReviewKind.TRIAL)
            writers.addWriters(
                    review.getWorkspaceId(),
                    pin,
                    known.tell(run, held.targets(), target -> Objects.requireNonNull(wires.get(target.getId()))));
        return body;
    }
}
