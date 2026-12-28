package de.tum.cit.aet.hephaestus.reviews.answers;

import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.practices.contract.WorkflowContentDTO;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptInputs;
import de.tum.cit.aet.hephaestus.reviews.context.CapturedInputs;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewCallLimits;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewInputFiles {
    public static final String FILE = "review.json";

    private final PracticeWorkflows workflows;
    private final ReviewJobAssignments assignments;
    private final AttemptInputs copies;
    private final ObjectMapper mapper;

    public Map<String, byte[]> build(ReviewJob job, PreparedJobInputs inputs, Instant deadline, int sessions) {
        var readiness = Objects.requireNonNull(inputs.automatedReviewReadinessReport());
        var open = assignments.open(job).stream()
                .filter(assignment -> readiness.decisions().stream()
                        .anyMatch(decision ->
                                assignment.practiceSlug().equals(decision.practiceSlug()) && readiness.runs(decision)))
                .toList();
        var byVersion = workflows.forVersions(
                job.getWorkspaceId(),
                open.stream()
                        .map(assignment -> assignment.practice().practiceVersionId())
                        .collect(Collectors.toSet()));
        var item = open.getFirst().item();
        var record = copies.captured(job)
                .map(CapturedInputs::item)
                .orElseThrow(() -> new IllegalStateException("The capture has no record for the reviewed item"));
        var packages = new LinkedHashMap<String, Package>();
        var standard = workflows.defaultWorkflow();
        packages.put("default", new Package(standard.digest(), standard.files()));

        var root = mapper.createObjectNode();
        var practices = root.putArray("practices");
        for (var assignment : open) {
            var definition = assignment.practice().definition();
            long version = assignment.practice().practiceVersionId();
            var workflow = Objects.requireNonNull(byVersion.get(version));
            var meta = Objects.requireNonNull(workflow.meta(), "A workflow must be rewritten before it runs");
            boolean usesDefault = workflow.digest().equals(standard.digest());
            String name = usesDefault ? "default" : assignment.practiceSlug();
            if (!usesDefault) {
                if (packages.containsKey(name)) name = "practice-" + version;
                packages.put(name, new Package(workflow.digest(), workflow.files()));
                addCallees(packages, workflow);
            }
            var value = practices.addObject();
            value.put("key", assignment.practiceSlug())
                    .put("slug", assignment.practiceSlug())
                    .put("name", definition.name())
                    .put("criteria", definition.criteria())
                    .put("workflow", name);
            value.set("limits", mapper.valueToTree(definition.reviewedBy().limits()));
            value.set("models", mapper.valueToTree(meta.models()));
            var about = definition.about();
            if (about == null || assignment.developerId() == null) value.putNull("about");
            else value.putObject("about").put("role", about.name()).put("name", about.name());
            var sources = value.putArray("sources");
            for (var source : definition.reads(assignment.practice().level()).sources())
                sources.addObject()
                        .put("kind", source.source().value())
                        .put("required", source.need() != ReadNeed.OPTIONAL);
        }

        root.put("kind", item.kind().value());
        root.put(
                "name",
                Objects.requireNonNullElse(
                        item.path(),
                        record.path("title")
                                .asString(
                                        record.path("name").asString(item.kind().value()))));
        root.set("item", record);
        root.put("scope", open.getFirst().practice().level() == PracticeLevel.MEMBER ? "SCAN" : "ITEM");
        root.put("deadline", deadline.toEpochMilli());
        root.putNull("budget"); // The server holds money, which the provider bills at its token rates.
        var limit = ReviewCallLimits.STANDARD;
        root.putObject("limits")
                .put("agentsAtOnce", sessions == 0 ? limit.agentsAtOnce() : Math.min(sessions, limit.agentsAtOnce()))
                .put("calls", limit.calls())
                .put("modelCallsOfAgent", limit.modelCallsOfAgent())
                .put("answerBytes", limit.answerBytes());
        root.set("review", mapper.valueToTree(review()));
        root.set("workflows", mapper.valueToTree(packages));
        return Map.of(FILE, mapper.writeValueAsBytes(root));
    }

    /** The practice's digest includes its frozen callees. The two shipped packages can change independently. */
    public Map<String, String> provenance(long workspaceId, ReviewAssignmentSnapshot assignment) {
        long version = assignment.practice().practiceVersionId();
        var content = workflows.forVersions(workspaceId, Set.of(version)).get(version);
        return content == null
                ? Map.of()
                : Map.of(
                        "review",
                        review().digest(),
                        "default",
                        workflows.defaultWorkflow().digest(),
                        "practice",
                        content.digest());
    }

    private static void addCallees(Map<String, Package> packages, WorkflowContentDTO workflow) {
        var called = new TreeMap<String, Map<String, String>>();
        workflow.files().forEach((path, text) -> {
            String[] parts = path.split("/", 3);
            if (parts.length == 3 && parts[0].equals("workflows"))
                called.computeIfAbsent(parts[1], key -> new TreeMap<>()).put(parts[2], text);
        });
        called.forEach((name, files) -> {
            var callee = new Package(digest(files), files);
            var prior = packages.putIfAbsent(name, callee);
            if (prior != null && !prior.digest().equals(callee.digest()))
                throw new IllegalStateException("The review has two frozen workflows with the same name " + name);
        });
    }

    private static Package review() {
        try {
            var files = Map.of(
                    "workflow.ts",
                    new ClassPathResource("workflows/review.ts").getContentAsString(StandardCharsets.UTF_8));
            return new Package(digest(files), files);
        } catch (IOException missing) {
            throw new UncheckedIOException(missing);
        }
    }

    private static String digest(Map<String, String> files) {
        var bytes = new TreeMap<String, byte[]>();
        files.forEach((path, content) -> bytes.put(path, content.getBytes(StandardCharsets.UTF_8)));
        return ProvenanceDigest.rootDigestHex(bytes);
    }

    private record Package(String digest, Map<String, String> files) {}
}
