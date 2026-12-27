package de.tum.cit.aet.hephaestus.mentor.composer;

import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.mentor.handler.CompositionAdmissions;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.FeedbackCompositionInputs;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.mentor.job.CompositionToolTrace;
import de.tum.cit.aet.hephaestus.mentor.job.ReviewCompositionContinuation;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptCustody;
import de.tum.cit.aet.hephaestus.reviews.handler.AdmissionConflictException;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * What a composition reads for one attempt: its plan, which is the request it composes for and the admitted results,
 * and the retained basis that a session renders from. The sessions and the closing of a composition read both.
 */
@Service
@ConditionalOnAgentRuntime
public class CompositionPlans {
    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

    private final CompositionAdmissions compositionAdmissions;
    private final ReviewCompositionContinuation continuation;
    private final ReviewJobAssignments assignments;
    private final ItemDescriptorRegistry items;
    private final ObjectMapper mapper;
    private final CompositionToolTrace toolTrace;
    private final ReviewAttemptCustody custody;
    private final Timer inputReads;

    public CompositionPlans(
            CompositionAdmissions compositionAdmissions,
            ReviewCompositionContinuation continuation,
            ReviewJobAssignments assignments,
            ItemDescriptorRegistry items,
            ObjectMapper mapper,
            CompositionToolTrace toolTrace,
            ReviewAttemptCustody custody,
            MeterRegistry meters) {
        this.compositionAdmissions = compositionAdmissions;
        this.continuation = continuation;
        this.assignments = assignments;
        this.items = items;
        this.mapper = mapper;
        this.toolTrace = toolTrace;
        this.custody = custody;
        this.inputReads = Timer.builder(AgentMetrics.AGENT_JOB_COMPOSITION_INPUTS_READ)
                .description("Reads of a composition's retained inputs from the database, which decode and verify every"
                        + " retained file")
                .register(meters);
    }

    /**
     * What one attempt composes: its identity, the request it composes for and the admitted results.
     *
     * @param privateFailure why the private read failed, or null when it did not
     */
    @SuppressWarnings("ArrayRecordComponent") // routing narrows a parsed request, so each reader parses its own
    record Plan(
            ResultAdmissionService.AdmissionIdentity identity,
            byte[] requestBytes,
            PrivateFeedback.Request request,
            Admission state,
            @Nullable String scope,
            @Nullable RuntimeException privateFailure) {
        /**
         * Private feedback needs the read that failed, so its step fails as the read did and another attempt composes it.
         * An answer that nothing is open would withhold it for good when the closing's own read works again.
         */
        void requirePrivateRead() {
            if (privateFailure != null) throw privateFailure;
        }
    }

    /** The attempt's plan, or null when the review has no destination to compose or no admitted result. */
    @Nullable
    Plan plan(ReviewJob job, ResultAdmissionService.AdmissionIdentity identity) {
        return plan(job, identity, Map.of(), false, null);
    }

    @Nullable
    Plan beforeAnswers(ReviewJob job, ResultAdmissionService.AdmissionIdentity identity) {
        return plan(job, identity, Map.of(), true, null);
    }

    /**
     * The plan as this attempt found it: its sessions render and check what earlier attempts decided, so what this
     * attempt published is its own work, not a decision it found. Closing counts both.
     */
    @Nullable
    Plan found(ReviewJob job, ResultAdmissionService.AdmissionIdentity identity, @Nullable String scope) {
        var own = new LinkedHashMap<String, Set<String>>();
        var decisions = toolTrace.decisions(identity);
        for (var published : decisions) {
            if (!Objects.equals(scope, published.scope())
                    || !published.published()
                    || published.destination() == FeedbackDestination.ON_WORK) continue;
            decisions.stream()
                    .filter(check -> Objects.equals(scope, check.scope())
                            && check.destination() == published.destination()
                            && Objects.equals(check.draftId(), published.draftId())
                            && check.proposal() != null)
                    .findFirst()
                    .ifPresent(check -> mapper.treeToValue(check.proposal(), FeedbackPackage.class)
                            .composition()
                            .forEach(piece -> piece.resultIds()
                                    .forEach(id -> own.computeIfAbsent(
                                                    published.destination().name(), ignored -> new LinkedHashSet<>())
                                            .add(id.toString()))));
        }
        return plan(job, identity, own, false, scope);
    }

    @Nullable
    Plan current(
            ReviewJob job,
            ResultAdmissionService.AdmissionIdentity identity,
            @Nullable String scope,
            boolean beforeAnswers) {
        return plan(job, identity, Map.of(), beforeAnswers, scope);
    }

    private @Nullable Plan plan(
            ReviewJob job,
            ResultAdmissionService.AdmissionIdentity identity,
            Map<String, Set<String>> own,
            boolean beforeAnswers,
            @Nullable String scope) {
        if (job.compositionUnrecorded()) return null;
        var review = assignments.review(job);
        var capabilities = items.descriptorFor(review.item().kind())
                .map(ItemDescriptor::copyCapabilities)
                .orElse(Set.of());
        byte[] requestBytes = FeedbackCompositionInputs.request(
                        review.kind(), review.origin(), Set.of(FeedbackDestination.values()), capabilities, mapper)
                .orElse(null);
        if (requestBytes == null) return null;
        var request = PrivateFeedback.Request.of(mapper.readTree(requestBytes)).orElse(null);
        if (request == null) return null;
        if (scope != null) request.destinations.remove("ON_WORK");
        else if (!compositionAdmissions.privateScopes(job).isEmpty())
            request.destinations.keySet().removeIf(destination -> !destination.equals("ON_WORK"));
        var decided = decided(job, own, scope);
        var read = scope != null
                ? compositionAdmissions.privateAdmission(job, scope, beforeAnswers)
                : beforeAnswers
                        ? compositionAdmissions.beforeAnswers(job)
                        : compositionAdmissions.compositionAdmission(job);
        var state = Admission.of(mapper.valueToTree(read.response()), decided)
                .forComposition(read.answeredProblems(), read.nothingNew());
        if (state.results().isEmpty()
                && state.nothingNew().isEmpty()
                && state.unavailablePrivate().isEmpty()) return null;
        return new Plan(identity, requestBytes, request, state, scope, read.privateFailure());
    }

    /**
     * The retained inputs a session renders from, with what the turns read of them.
     *
     * @param notReached the practices with no admitted result, which only a private turn may name
     */
    record Basis(
            ComposerFiles files,
            CapturedWork captured,
            JsonNode folderIndex,
            JsonNode practiceIndex,
            List<String> practiceSlugs,
            List<String> notReached) {}

    /**
     * The basis of the plan's attempt. Custody is checked on every call, so an erasure or an expiry stops the next
     * call; the retained files are read once for the attempt while they stay the same, because a composition renders
     * from them on every route and each read decodes and verifies every retained file. Inputs released while they were
     * read are not used: an erasure then answers as erased, and any other release as a claim that ended.
     */
    Basis basis(ReviewJob job, Plan plan) {
        String digest = continuation.requireRetained(job);
        var inputs = custody.retained(plan.identity(), digest, () -> read(job));
        if (inputs == null) {
            continuation.requireRetained(job);
            throw new ResultAdmissionService.StaleAttemptException();
        }
        var files = ComposerTurns.workspace(inputs, plan.requestBytes(), plan.state());
        JsonNode folderIndex = files.json(SandboxLayout.MANIFEST_PATH, mapper).orElse(JSON.missingNode());
        JsonNode practiceIndex =
                files.json(ComposerFiles.PRACTICE_INDEX, mapper).orElse(JSON.arrayNode());
        if (plan.scope() != null) {
            // The capture has one earlier-problems file without a subject. Its words cannot be attributed.
            files.remove(ComposerFiles.problems());
            files.remove("INDEX.md");
            var selected = JSON.arrayNode();
            Js.listOf(practiceIndex).stream()
                    .filter(practice -> plan.state().admittedPractices().contains(Evidence.text(practice.path("slug"))))
                    .forEach(selected::add);
            practiceIndex = selected;
            files.put(ComposerFiles.PRACTICE_INDEX, mapper.writeValueAsBytes(selected));
        }
        return new Basis(
                files,
                new CapturedWork(files, mapper),
                folderIndex,
                practiceIndex,
                plan.scope() == null
                        ? ComposerTurns.practiceSlugs(practiceIndex)
                        : plan.state().admittedPractices().stream().sorted().toList(),
                ComposerTurns.notReached(practiceIndex, plan.state().admittedPractices()));
    }

    private ReviewAttemptCustody.Retained read(ReviewJob job) {
        var sample = Timer.start();
        try {
            return continuation.retained(job);
        } finally {
            sample.stop(inputReads);
        }
    }

    /** The results that each destination's prepared pieces decide, without the results in {@code own}. */
    private Map<String, Set<String>> decided(ReviewJob job, Map<String, Set<String>> own, @Nullable String scope) {
        var decided = new LinkedHashMap<String, Set<String>>();
        var progress = scope == null
                ? compositionAdmissions.privateProgress(job)
                : compositionAdmissions.privateProgress(job, scope);
        progress.decidedByDestination().forEach((destination, results) -> {
            var ids = new LinkedHashSet<String>();
            results.forEach(id -> ids.add(id.toString()));
            ids.removeAll(own.getOrDefault(destination.name(), Set.of()));
            decided.put(destination.name(), ids);
        });
        return decided;
    }

    List<String> privateScopes(ReviewJob job, Set<String> keys) {
        var scopes = compositionAdmissions.privateScopes(job);
        for (String key : keys) {
            if (scopes.stream()
                    .noneMatch(scope -> key.equals(scope + "/PRACTICE_PAGE") || key.equals(scope + "/CONVERSATION")))
                throw new AdmissionConflictException();
        }
        return scopes;
    }
}
