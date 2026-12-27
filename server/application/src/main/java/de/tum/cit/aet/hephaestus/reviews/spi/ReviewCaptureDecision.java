package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.work.evidence.NotReadLine;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.TreeSet;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

public record ReviewCaptureDecision(
        long practiceId,
        ReviewPracticeStatus status,
        @Nullable String reason,
        JsonNode facts) {
    /** The fact that holds the digest of what the practice's capture read, so that a later request can compare it. */
    public static final String SOURCE_FINGERPRINTS = "sourceFingerprints";

    /**
     * The fact that holds the limitation codes of each source that the capture read only in part, by source kind. A
     * source with an empty list was read in part, and its collector named no cause. The job's manifest, which has the
     * same codes, is deleted long before the results are.
     */
    public static final String LEFT_OUT = "leftOut";

    public ReviewCaptureDecision {
        facts = facts.deepCopy();
    }

    @Override
    public JsonNode facts() {
        return facts.deepCopy();
    }

    public static boolean leftSomethingOut(@Nullable JsonNode facts) {
        return facts != null && !facts.path(LEFT_OUT).isEmpty();
    }

    /**
     * What a capture left out of the sources that a result rests on, in one line for the result's reader.
     *
     * @param facts the recorded facts of the capture
     * @param sourceKinds the sources that the result cites or consulted
     * @return null when nothing is known to be left out of them
     */
    public static @Nullable String notRead(@Nullable JsonNode facts, Collection<String> sourceKinds) {
        if (facts == null) return null;
        var partial = new ArrayList<List<String>>();
        for (var kind : new TreeSet<>(sourceKinds)) {
            var codes = facts.path(LEFT_OUT).path(kind);
            if (codes.isArray())
                partial.add(codes.valueStream().map(JsonNode::asString).toList());
        }
        return NotReadLine.of(partial);
    }
}
