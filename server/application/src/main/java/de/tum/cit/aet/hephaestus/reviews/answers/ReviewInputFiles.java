package de.tum.cit.aet.hephaestus.reviews.answers;

import de.tum.cit.aet.hephaestus.agentruns.run.model.FrozenRunModel;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.reviews.answers.ReviewWorkflows.FrozenWorkflow;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptInputs;
import de.tum.cit.aet.hephaestus.reviews.context.CapturedInputs;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewCallLimits;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewInputFiles {
    public static final String FILE = "review.json";

    private static final String THREADS = "context/review_threads.json";

    private final PracticeWorkflows workflows;
    private final ReviewWorkflows shipped;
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
        var assigned = assignments.load(job);
        var item = assigned.getFirst().item();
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
        var budget = job.getConfigSnapshot().path(ReviewJob.PLANNING_BUDGET);
        root.set("budget", budget.isIntegralNumber() ? budget : mapper.nullNode());
        var people = new LinkedHashMap<Long, ObjectNode>();
        var all = root.putArray("people");
        for (var assignment : assigned) {
            for (var account : assignment.people()) {
                var role = Objects.requireNonNull(
                        assignment.practice().definition().about());
                var person = personOf(job, record, inputs, assignment, account);
                var value = people.computeIfAbsent(account, id -> {
                    var entry = all.addObject().put("id", Long.toString(id)).put("name", person.name());
                    entry.putArray("roles");
                    entry.putArray("identities").add(Long.toString(id));
                    return entry;
                });
                var roles = value.withArray("roles");
                if (!roles.valueStream().anyMatch(r -> role.name().equals(r.asString()))) roles.add(role.name());
                var ids = value.withArray("identities");
                for (String id : person.identities())
                    if (!ids.valueStream().anyMatch(v -> id.equals(v.asString()))) ids.add(id);
            }
        }
        var practices = root.putArray("practices");
        for (var assignment : open) {
            var definition = assignment.practice().definition();
            long version = assignment.practice().practiceVersionId();
            var workflow = Objects.requireNonNull(byVersion.get(version));
            String name = workflow.digest().equals(standard.digest()) ? "default" : workflow.digest();
            packages.putIfAbsent(name, new FrozenWorkflow(workflow.digest(), workflow.files()));
            var value = practices.addObject();
            value.put("key", assignment.practiceSlug())
                    .put("name", definition.name())
                    .put("workflow", name);
            var practiceText = new StringBuilder(definition.name()).append("\n\n");
            var holders = value.putArray("people");
            for (var account : assignment.people()) {
                var person = Objects.requireNonNull(people.get(account)).deepCopy();
                person.remove("identities");
                holders.add(person);
            }
            practiceText.append(definition.criteria());
            var limits = assignment.practice().limits();
            if (!limits.isEmpty())
                practiceText.append("\n\nOutside the practice:\n").append(String.join("\n", limits));
            value.put("text", practiceText.toString());
            var sources = value.putArray("sources");
            for (var source : assignment.practice().reads())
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
        var review = assignments.review(job);
        root.put("scope", review.kind() == ReviewKind.SCAN ? "SCAN" : "ITEM");
        root.put("deadline", deadline.toEpochMilli());
        root.put("trial", review.kind() == ReviewKind.TRIAL);
        model(root, model);
        limits(root, sessions);
        root.set("review", earlier == null ? mapper.valueToTree(shipped.review()) : earlier.path("review"));
        root.set("feedback", feedback(earlier, model != null && feedbackEligible(review), true));
        root.set("workflows", mapper.valueToTree(packages));
        return Map.of(FILE, mapper.writeValueAsBytes(root));
    }

    private static void limits(ObjectNode root, int sessions) {
        var limit = ReviewCallLimits.STANDARD;
        root.putObject("limits")
                .put("agentsAtOnce", sessions == 0 ? limit.agentsAtOnce() : Math.min(sessions, limit.agentsAtOnce()))
                .put("calls", limit.calls())
                .put("modelCallsOfAgent", limit.modelCallsOfAgent())
                .put("answerBytes", limit.answerBytes());
    }

    private static void model(ObjectNode root, @Nullable FrozenRunModel model) {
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
    }

    public Map<String, byte[]> feedbackOnly(
            ReviewJob job, Instant deadline, int sessions, @Nullable FrozenRunModel model) {
        var saved = fromCapture(mapper, job.getCapture());
        if (!(saved instanceof ObjectNode earlier))
            throw new IllegalStateException("The saved results have no recorded workflow inputs");
        var input = mapper.createObjectNode();
        input.put("kind", earlier.path("kind").asString());
        input.put("name", "Feedback").put("scope", "ITEM").put("trial", false);
        var budget = job.getConfigSnapshot().path(ReviewJob.PLANNING_BUDGET);
        input.set("budget", budget.isIntegralNumber() ? budget : mapper.nullNode());
        input.putNull("item").putArray("practices");
        input.putArray("people");
        input.putObject("workflows");
        input.set("review", mapper.valueToTree(shipped.review()));
        input.set("feedback", feedback(earlier, sessions > 0 && feedbackEligible(assignments.review(job)), false));
        model(input, model);
        input.put("deadline", deadline.toEpochMilli());
        limits(input, sessions);
        return Map.of(FILE, mapper.writeValueAsBytes(input));
    }

    private ObjectNode feedback(@Nullable JsonNode earlier, boolean enabled, boolean measuring) {
        ObjectNode source = earlier != null && earlier.path("feedback") instanceof ObjectNode frozen
                ? frozen.deepCopy()
                : mapper.valueToTree(shipped.feedback());
        return source.put("enabled", enabled).put("measuring", measuring);
    }

    private static boolean feedbackEligible(ReviewSnapshot review) {
        return review.kind() == ReviewKind.ITEM
                && review.origin() != ReviewOrigin.BACKFILL
                && !review.item().kind().isCapturedWork();
    }

    private record Person(String name, List<String> identities) {}

    private Person personOf(
            ReviewJob job,
            JsonNode record,
            PreparedJobInputs inputs,
            ReviewAssignmentSnapshot practice,
            long accountId) {
        var role = Objects.requireNonNull(practice.practice().definition().about());
        var item = practice.item().kind().value();
        String account = Long.toString(accountId);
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
            if (inputs.filesOnDisk().containsKey(THREADS)) {
                var recipient = mapper.readTree(copies.content(job, THREADS)).path("reviewRecipient");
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
        var groups = capture.putObject("workflowPractices");
        for (var practice : input.path("practices")) {
            groups.withArray(practice.path("workflow").asString())
                    .add(practice.path("key").asString());
        }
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
}
