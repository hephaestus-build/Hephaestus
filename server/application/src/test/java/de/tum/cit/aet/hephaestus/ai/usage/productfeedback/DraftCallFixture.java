package de.tum.cit.aet.hephaestus.ai.usage.productfeedback;

import de.tum.cit.aet.hephaestus.ai.providers.runtime.TextCallbacks;
import de.tum.cit.aet.hephaestus.ai.usage.productfeedback.drafting.ProductFeedbackDrafts.Subject;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.util.Optional;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** Opens and measures the model call of a report draft with the requests that the runtime sends. */
public record DraftCallFixture(TextCallbacks runs, Subject draft, int attempt) {
    public DraftCallFixture(TextCallbacks runs, Subject draft) {
        this(runs, draft, 1);
    }

    /** The same call again, after an attempt without an answer. */
    public DraftCallFixture again() {
        return new DraftCallFixture(runs, draft, attempt + 1);
    }

    private TextCallbacks.Call call() {
        // The runtime also names the call after its run, so two generations never share a name.
        return new TextCallbacks.Call(
                draft.key(), CanonicalDigest.sha256Hex(draft.key()), attempt, CanonicalDigest.sha256Hex("prompt"));
    }

    public JsonNode reserve() {
        return runs.reserve(call(), "text", 80);
    }

    /** Reserves the call, which must not wait. */
    public UUID open() {
        return UUID.fromString(reserve().required("lease").asString());
    }

    /** Empty when an erasure took the report first. */
    public Optional<UUID> openIfCurrent() {
        try {
            return Optional.of(open());
        } catch (IllegalArgumentException denied) {
            return Optional.empty();
        }
    }

    public JsonNode send(UUID call) {
        return runs.dispatch(call(), call.toString());
    }

    public void complete(UUID call) {
        var body = settlement(call, "usable");
        body.putObject("response").put("id", "answer").put("digest", CanonicalDigest.sha256Hex("answer"));
        body.putObject("usage")
                .put("input", 10)
                .put("output", 2)
                .put("cached", 0)
                .put("elapsedMs", 5);
        runs.settle(call(), body, "usable-" + call);
    }

    public void lose(UUID call) {
        runs.settle(call(), settlement(call, "uncertain").put("reason", "UNCERTAIN"), "uncertain-" + call);
    }

    private static ObjectNode settlement(UUID call, String end) {
        return JsonNodeFactory.instance
                .objectNode()
                .put("lease", call.toString())
                .put("end", end);
    }
}
