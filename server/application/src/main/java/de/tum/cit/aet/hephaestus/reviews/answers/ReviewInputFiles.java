package de.tum.cit.aet.hephaestus.reviews.answers;

import de.tum.cit.aet.hephaestus.agentruns.run.model.FrozenRunModel;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptInputs;
import de.tum.cit.aet.hephaestus.reviews.context.CapturedInputs;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewCallLimits;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewInputFiles {
    public static final String FILE = "review.json";

    private final PracticeWorkflows workflows;
    private final ReviewJobAssignments assignments;
    private final AttemptInputs copies;
    private final ObjectMapper mapper;

    public Map<String, byte[]> build(
            ReviewJob job, PreparedJobInputs inputs, Instant deadline, int sessions, @Nullable FrozenRunModel model) {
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
        var packages = new LinkedHashMap<String, FrozenWorkflow>();
        var earlier = fromCapture(mapper, job.getCapture());
        if (earlier != null)
            earlier.path("workflows")
                    .properties()
                    .forEach(entry ->
                            packages.put(entry.getKey(), mapper.treeToValue(entry.getValue(), FrozenWorkflow.class)));
        var standard = workflows.defaultWorkflow();
        packages.putIfAbsent("default", new FrozenWorkflow(standard.digest(), standard.files()));

        var root = mapper.createObjectNode();
        var practices = root.putArray("practices");
        for (var assignment : open) {
            var definition = assignment.practice().definition();
            long version = assignment.practice().practiceVersionId();
            var workflow = Objects.requireNonNull(byVersion.get(version));
            boolean usesDefault = workflow.digest().equals(standard.digest());
            String name = usesDefault ? "default" : assignment.practiceSlug();
            if (!usesDefault) {
                if (name.equals("default")) name = "practice-" + version;
                packages.putIfAbsent(name, new FrozenWorkflow(workflow.digest(), workflow.files()));
            }
            var value = practices.addObject();
            value.put("key", assignment.practiceSlug())
                    .put("name", definition.name())
                    .put("workflow", name);
            var practiceText = new StringBuilder(definition.name()).append("\n\n");
            var about = definition.about();
            var identities = value.putArray("identities");
            if (about == null || assignment.developerId() == null) value.putNull("person");
            else {
                var person = personOf(record, inputs, assignment);
                value.putObject("person").put("role", about.name()).put("name", person.name());
                person.identities().forEach(identities::add);
            }
            practiceText.append(definition.criteria());
            if (!definition.reviewedBy().limits().isEmpty())
                practiceText
                        .append("\n\nOutside the practice:\n")
                        .append(definition.reviewedBy().limits().stream()
                                .map(limit -> limit.description())
                                .collect(Collectors.joining("\n")));
            var budget = job.getConfigSnapshot().path(ReviewJob.PLANNING_BUDGET);
            value.set("budget", budget.isIntegralNumber() ? budget : mapper.nullNode());
            value.put("text", practiceText.toString());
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
        root.put("scope", assignments.review(job).kind() == ReviewKind.SCAN ? "SCAN" : "ITEM");
        root.put("deadline", deadline.toEpochMilli());
        root.put("trial", assignments.review(job).kind() == ReviewKind.TRIAL);
        var strong = root.putObject("models").putNull("quick").putObject("strong");
        strong.put("id", model == null ? "program" : model.upstreamModelId());
        int contextTokens = model == null ? 128_000 : Objects.requireNonNullElse(model.contextWindow(), 128_000);
        strong.put("contextTokens", contextTokens);
        var efforts = strong.putArray("efforts");
        if (model != null && model.reasoningEffort() != null) {
            switch (model.reasoningEffort()) {
                case LOW, MINIMAL -> efforts.add("low");
                case MEDIUM -> efforts.add("low").add("medium");
                case HIGH, XHIGH, MAX -> efforts.add("low").add("medium").add("high");
                case NONE -> {}
            }
        }
        var limit = ReviewCallLimits.STANDARD;
        root.putObject("limits")
                .put("agentsAtOnce", sessions == 0 ? limit.agentsAtOnce() : Math.min(sessions, limit.agentsAtOnce()))
                .put("calls", limit.calls())
                .put("modelCallsOfAgent", limit.modelCallsOfAgent())
                .put("answerBytes", limit.answerBytes());
        root.set("review", earlier == null ? mapper.valueToTree(review()) : earlier.path("review"));
        root.set("workflows", mapper.valueToTree(packages));
        return Map.of(FILE, mapper.writeValueAsBytes(root));
    }

    private record Person(String name, List<String> identities) {}

    private Person personOf(JsonNode record, PreparedJobInputs inputs, ReviewAssignmentSnapshot practice) {
        var role = Objects.requireNonNull(practice.practice().definition().about());
        var item = practice.item().kind().value();
        String account = String.valueOf(practice.developerId());
        if (item.equals("chat.thread")) {
            var identities = new LinkedHashSet<String>();
            identities.add(account);
            String name = role.name();
            for (var message : record.path("messages")) {
                if (!account.equals(message.path("accountId").asString())) continue;
                String nativeAccount = message.path("author").asString("");
                if (!nativeAccount.isBlank()) identities.add(nativeAccount);
                String login = message.path("authorLogin").asString("");
                if (!login.isBlank()) identities.add(login);
                name = message.path("authorName")
                        .asString(message.path("author").asString(name));
            }
            return new Person(name, List.copyOf(identities));
        }
        if (role.name().equals("REVIEWER")) {
            Path threads = inputs.filesOnDisk().get("context/review_threads.json");
            if (threads != null) {
                var recipient = mapper.readTree(threads).path("reviewRecipient");
                return new Person(
                        recipient.path("author").asString(role.name()), identities(recipient, "authorId", "author"));
            }
        }
        if (role.name().equals("AUTHOR") && record.has("author_id"))
            return new Person(record.path("author").asString(role.name()), identities(record, "author_id", "author"));
        if (role.name().equals("MERGER"))
            return new Person(
                    record.path("merged_by").asString(role.name()), identities(record, "merged_by_id", "merged_by"));
        return new Person(
                role.name().equals("AUTHOR") ? record.path("author").asString(role.name()) : role.name(), List.of());
    }

    private static List<String> identities(JsonNode person, String account, String login) {
        return Stream.of(person.path(account).asString(""), person.path(login).asString(""))
                .filter(value -> !value.isBlank())
                .distinct()
                .toList();
    }

    public void retainMetadata(ObjectNode capture, Map<String, byte[]> files) {
        byte[] bytes = files.get(FILE);
        if (bytes == null) return;
        var input = mapper.readTree(bytes);
        var meta = capture.putObject("workflowMeta");
        var digests = capture.putObject("workflowDigests");
        retainWorkflow(meta, digests, "review", input.path("review"));
        input.path("workflows")
                .properties()
                .forEach(entry -> retainWorkflow(meta, digests, entry.getKey(), entry.getValue()));
    }

    private void retainWorkflow(ObjectNode meta, ObjectNode digests, String name, JsonNode workflow) {
        digests.put(name, workflow.path("digest").asString());
        var files = workflow.path("files");
        meta.set(
                name,
                mapper.valueToTree(workflows.meta(files.path("workflow.ts").asString())));
        files.properties().stream()
                .filter(entry -> entry.getKey().matches("workflows/[^/]+/workflow\\.ts"))
                .forEach(entry -> meta.set(
                        name + "/" + entry.getKey().split("/", -1)[1],
                        mapper.valueToTree(workflows.meta(entry.getValue().asString()))));
    }

    static @Nullable JsonNode fromCapture(ObjectMapper mapper, @Nullable JsonNode capture) {
        if (capture == null) return null;
        var encoded = capture.path("program").path("files").path(FILE);
        return encoded.isString() ? mapper.readTree(Base64.getDecoder().decode(encoded.asString())) : null;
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

    private static FrozenWorkflow review() {
        try {
            var files = Map.of(
                    "workflow.ts",
                    new ClassPathResource("workflows/review.ts").getContentAsString(StandardCharsets.UTF_8));
            return new FrozenWorkflow(digest(files), files);
        } catch (IOException missing) {
            throw new UncheckedIOException(missing);
        }
    }

    private static String digest(Map<String, String> files) {
        var bytes = new TreeMap<String, byte[]>();
        files.forEach((path, content) -> bytes.put(path, content.getBytes(StandardCharsets.UTF_8)));
        return ProvenanceDigest.rootDigestHex(bytes);
    }

    private record FrozenWorkflow(String digest, Map<String, String> files) {}
}
