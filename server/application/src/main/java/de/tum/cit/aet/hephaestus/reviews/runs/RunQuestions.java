package de.tum.cit.aet.hephaestus.reviews.runs;

import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.require;
import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.text;

import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.evidence.EvidenceWriters;
import de.tum.cit.aet.hephaestus.learning.version.Criteria;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionChecks;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** What a run of a Workflow with criteria gets in place of targets. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class RunQuestions {
    private final Criteria criteria;
    private final CriterionChecks checks;
    private final EvidenceWriters writers;

    Optional<Criteria.Questions> of(ReviewRun run) {
        return run.getVersion().has("blocked")
                ? Optional.empty()
                : criteria.of(run.getWorkspaceId(), Long.parseLong(text(run.getVersion(), "id")));
    }

    /** Adds the questions to the start of the run, or returns false when its Workflow has targets. */
    boolean add(RunAuthority.Locked held, JsonNode pin, ObjectNode body) {
        var asked = of(held.run()).orElse(null);
        if (asked == null) return false;
        var review = held.review();
        // A test of a Workflow compares the judgment of each target, and a run of criteria has none.
        require(review.getKind() != ReviewKind.TRIAL, "unsupported");
        var questions = body.putObject("questions");
        questions.set("reads", asked.reads());
        var list = questions.putArray("criteria");
        for (var one : asked.all()) {
            // No read names the people of an item by their role yet, so a run cannot tell whose work it is.
            require(!one.words().path("responsible").path("scope").asString("").equals("ITEM"), "unsupported");
            var criterion = ((ObjectNode) one.words().deepCopy()).put("version", Long.toString(one.versionId()));
            criterion.set("basis", one.basis());
            list.add(criterion);
        }
        var names = questions.putObject("names");
        PartNames.ALL.forEach(names::put);
        long workspace = review.getWorkspaceId();
        var workflow = text(held.run().getVersion(), "workflow");
        var keys = new HashSet<String>();
        var decided = new HashSet<Long>();
        tell(questions.putArray("earlier"), checks.findings(workspace, review.getItemId(), workflow), keys, decided);
        tell(
                questions.putArray("corrections"),
                checks.corrections(workspace, review.getItemId(), workflow),
                keys,
                decided);
        writers.addWriters(workspace, pin, new EvidenceWriters.Writers(keys, decided));
        return true;
    }

    private static void tell(ArrayNode list, List<CriterionChecks.Earlier> all, Set<String> keys, Set<Long> decided) {
        for (var one : all) {
            list.add(one.told());
            one.people().forEach(person -> keys.add(SourceDependencies.writer(person)));
            if (one.account() != null) decided.add(one.account());
        }
    }
}
