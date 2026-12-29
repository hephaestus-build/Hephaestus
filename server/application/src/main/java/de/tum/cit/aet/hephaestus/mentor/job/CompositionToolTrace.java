package de.tum.cit.aet.hephaestus.mentor.job;

import de.tum.cit.aet.hephaestus.mentor.basis.PrivateSources;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewCompositionBasisRepository;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Tool arguments and outcomes, without the value of a key, share the original composition capsule's custody and expiry.
 * Each call also keeps what it decided, typed, so that the composition reads these back instead of trusting what its
 * loop remembers.
 *
 * <p>The trace is the only home of three facts of an attempt's own work: the package each check accepted under its
 * draft ID, the reason the server refused a publication, and which packages the attempt itself published. None of them
 * is a guardrail. Whether a destination is decided lives in its prepared feedback rows, and publication reads those.
 * So when the trace reaches its byte budget, a call keeps only its decision, or nothing; it never fails. A check kept
 * without its package can no longer be published, a lost refusal withholds as not composed, and a lost publication only
 * mislabels this attempt's decision as an earlier one in the turns that follow.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class CompositionToolTrace {
    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

    private final ResultAdmissionService admission;
    private final ReviewCompositionBasisRepository bases;
    private final ReviewCompositionContinuation continuation;
    private final ObjectMapper mapper;

    /**
     * What one tool call decided at its destination.
     *
     * @param draftId the draft a passing check returned
     * @param proposal the package that check accepted, exactly as the server built it
     * @param published whether the call accepted a publication
     * @param refusal the reason the server refused a publication for its context
     */
    public record Decision(
            FeedbackDestination destination,
            @Nullable String draftId,
            @Nullable JsonNode proposal,
            boolean published,
            @Nullable FeedbackStopReason refusal,
            @Nullable String scope) {
        public Decision(
                FeedbackDestination destination,
                @Nullable String draftId,
                @Nullable JsonNode proposal,
                boolean published,
                @Nullable FeedbackStopReason refusal) {
            this(destination, draftId, proposal, published, refusal, null);
        }

        public static Decision none(FeedbackDestination destination) {
            return new Decision(destination, null, null, false, null);
        }
    }

    @Transactional
    public void record(
            ResultAdmissionService.AdmissionIdentity identity,
            String callId,
            String tool,
            JsonNode arguments,
            String outcome,
            Decision decision) {
        continuation.holdRecoveryCustody();
        var job = admission.ownedJob(identity);
        continuation.requireRetained(job);
        var trace = trace(identity);
        long room = JobEvidenceFiles.TRACE_BYTE_BUDGET - size(trace) - 1;
        var entry = JSON.objectNode()
                .put("attempt", identity.attempt())
                .put("callId", callId)
                .put("tool", tool)
                .put("destination", decision.destination().name());
        if (decision.scope() != null) entry.put("scope", decision.scope());
        if (decision.draftId() != null) entry.put("draftId", decision.draftId());
        if (decision.published()) entry.put("published", true);
        if (decision.refusal() != null) entry.put("refusal", decision.refusal().name());
        var full = entry.deepCopy();
        // A refused draft can hold the key that it was refused for. The proposal that a check accepted holds none.
        full.set("arguments", CredentialForm.withoutValues(arguments));
        full.put("outcome", CredentialForm.withoutValues(outcome));
        if (decision.proposal() != null) full.set("proposal", decision.proposal());
        ObjectNode kept;
        if (size(full) <= room) kept = full;
        else if (size(entry) <= room) kept = entry.put("cut", true);
        else return;
        append(identity, kept);
    }

    /**
     * Record the read before releasing a private turn. The attempt owns the job lock. If the record cannot fit,
     * no turn leaves the server. An earlier complete record must never vouch for a later, unrecorded read.
     */
    @Transactional
    public void recordSources(
            ResultAdmissionService.AdmissionIdentity identity,
            FeedbackDestination destination,
            @Nullable String scope,
            PrivateSources read) {
        continuation.holdRecoveryCustody();
        var job = admission.ownedJob(identity);
        continuation.requireRetained(job);
        var trace = trace(identity);
        var previous = sources(trace, identity.attempt(), destination, scope);
        if (previous != null && previous.union(read).equals(previous)) return;
        var entry = JSON.objectNode().put("attempt", identity.attempt()).put("privateDestination", destination.name());
        if (scope != null) entry.put("scope", scope);
        entry.set("sources", mapper.valueToTree(read));
        if (size(trace) + size(entry) + 1 > JobEvidenceFiles.TRACE_BYTE_BUDGET)
            throw new IllegalStateException("The private composition read exceeds the trace limit.");
        append(identity, entry);
    }

    private void append(ResultAdmissionService.AdmissionIdentity identity, ObjectNode entry) {
        // Retention can remove the row after the custody check: the call then answers that the inputs are gone, never
        // that it was recorded.
        if (bases.appendTool(identity.workspaceId(), identity.jobId(), entry.toString()) != 1) throw removed();
    }

    @Transactional
    public @Nullable PrivateSources sources(
            ResultAdmissionService.AdmissionIdentity identity,
            FeedbackDestination destination,
            @Nullable String scope) {
        var job = admission.ownedJob(identity);
        continuation.requireRetained(job);
        return sources(trace(identity), identity.attempt(), destination, scope);
    }

    private @Nullable PrivateSources sources(
            JsonNode trace, int attempt, FeedbackDestination destination, @Nullable String scope) {
        PrivateSources read = null;
        for (JsonNode entry : trace) {
            if (entry.path("attempt").asInt(-1) != attempt
                    || !Objects.equals(scope, entry.path("scope").asString(null))
                    || !destination
                            .name()
                            .equals(entry.path("privateDestination").asString(""))) continue;
            var next = mapper.treeToValue(entry.path("sources"), PrivateSources.class);
            read = read == null ? next : read.union(next);
        }
        return read;
    }

    /** The job's tool trace alone: the retained files stay in the database. */
    private JsonNode trace(ResultAdmissionService.AdmissionIdentity identity) {
        return mapper.readTree(
                bases.findTrace(identity.workspaceId(), identity.jobId()).orElseThrow(CompositionToolTrace::removed));
    }

    private static ReviewCompositionContinuation.InputsUnavailableException removed() {
        return new ReviewCompositionContinuation.InputsUnavailableException("The original inputs were removed", false);
    }

    private static long size(JsonNode node) {
        return node.toString().getBytes(StandardCharsets.UTF_8).length;
    }

    /** What this attempt's tool calls decided, in the order they ran. */
    @Transactional
    public List<Decision> decisions(ResultAdmissionService.AdmissionIdentity identity) {
        var job = admission.ownedJob(identity);
        continuation.requireRetained(job);
        var decisions = new ArrayList<Decision>();
        for (JsonNode entry : trace(identity)) {
            if (entry.path("attempt").asInt(-1) != identity.attempt() || !entry.hasNonNull("destination")) continue;
            JsonNode proposal = entry.path("proposal");
            decisions.add(new Decision(
                    FeedbackDestination.valueOf(entry.path("destination").asString()),
                    entry.path("draftId").asString(null),
                    proposal.isMissingNode() ? null : proposal,
                    entry.path("published").asBoolean(false),
                    entry.hasNonNull("refusal")
                            ? FeedbackStopReason.valueOf(entry.path("refusal").asString())
                            : null,
                    entry.path("scope").asString(null)));
        }
        return decisions;
    }
}
