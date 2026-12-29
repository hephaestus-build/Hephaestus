package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import java.util.Collection;
import java.util.LinkedHashMap;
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
     * same codes, is deleted long before the results are. {@link #leftOutCodes} gives the codes to record.
     */
    public static final String LEFT_OUT = "leftOut";

    /**
     * The fact that lists the sources of the reviewed work itself that the practice reads. A result speaks for them also
     * when it names none of them, such as a Not met on something that the work lacks.
     */
    public static final String OWN_SOURCES = "ownSources";

    public ReviewCaptureDecision {
        facts = facts.deepCopy();
    }

    @Override
    public JsonNode facts() {
        return facts.deepCopy();
    }

    /**
     * The codes to record for one source, without the refusal of a person whose words were left out. A wording of its own
     * would tell the reader about the refusal, so beside another code it is dropped, and alone it reads as an ordinary
     * gap of the source.
     *
     * @param ordinaryGap a code that the source also gives for another reason, or null to record a gap without a cause
     */
    public static List<String> leftOutCodes(List<String> limitations, @Nullable String ordinaryGap) {
        if (!limitations.contains(SourceCaptureState.Available.WORDS_LEFT_OUT)) return limitations;
        var others = limitations.stream()
                .filter(code -> !code.equals(SourceCaptureState.Available.WORDS_LEFT_OUT))
                .toList();
        if (!others.isEmpty() || ordinaryGap == null) return others;
        return List.of(ordinaryGap);
    }

    public static boolean leftSomethingOut(@Nullable JsonNode facts) {
        return facts != null && !facts.path(LEFT_OUT).isEmpty();
    }

    /**
     * What a capture left out, in one line for the result's reader. It covers the practice's {@link #OWN_SOURCES} and the
     * sources that the result names.
     *
     * @param facts the recorded facts of the capture
     * @param sourceKinds the sources that the result cites or consulted
     * @return null when nothing is known to be left out of them
     */
    public static @Nullable String notRead(@Nullable JsonNode facts, Collection<String> sourceKinds) {
        if (facts == null) return null;
        var kinds = new TreeSet<>(sourceKinds);
        facts.path(OWN_SOURCES).forEach(kind -> kinds.add(kind.asString()));
        var partial = new LinkedHashMap<String, List<String>>();
        for (var kind : kinds) {
            var codes = facts.path(LEFT_OUT).path(kind);
            if (codes.isArray())
                partial.put(kind, codes.valueStream().map(JsonNode::asString).toList());
        }
        return NotReadLine.of(partial);
    }
}
