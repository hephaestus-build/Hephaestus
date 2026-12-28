package de.tum.cit.aet.hephaestus.reviews.review.report;

import de.tum.cit.aet.hephaestus.reviews.review.ReuseCandidateQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedProblemSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.Comparison;
import de.tum.cit.aet.hephaestus.reviews.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
public class ProblemComparison {
    private final JsonMapper json;

    public ProblemComparison(JsonMapper json) {
        this.json = json;
    }

    public String identity(long practiceId, long itemId, ProblemCandidate problem, String ownPath, int ordinal) {
        if (problem.key() != null) return "key:" + problem.key();
        var primary = problem.citations().stream()
                .filter(c -> c.path().equals(ownPath))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("A keyless scan problem needs its own-file witness."));
        return "scheme-1:"
                + sha256(json.writeValueAsString(List.of(
                        1,
                        Long.toString(practiceId),
                        Long.toString(itemId),
                        primary.sourceKind().value(),
                        normalize(primary.quote()),
                        ordinal)));
    }

    public Map<String, AdmittedProblemSnapshot> identities(AdmittedResultSnapshot result, String ownPath) {
        var ordinals = new HashMap<String, Integer>();
        var keys = new LinkedHashMap<String, AdmittedProblemSnapshot>();
        for (var problem : result.problems()) {
            var own = problem.candidate().citations().stream()
                    .filter(c -> c.path().equals(ownPath))
                    .findFirst();
            if (problem.candidate().key() == null && own.isEmpty()) continue;
            var quote = own.isEmpty()
                    ? ""
                    : ProblemComparison.normalize(own.orElseThrow().quote());
            int ordinal = ordinals.merge(quote, 1, Integer::sum) - 1;
            keys.put(
                    identity(
                            result.candidate().practiceId(),
                            result.candidate().itemId(),
                            problem.candidate(),
                            ownPath,
                            ordinal),
                    problem);
        }
        return keys;
    }

    /**
     * The problems of an item review's result by identity: the problem's key, or else its first citation, which plays the
     * part of a scan problem's own-file witness. An item review has no assigned file, and every admitted problem cites.
     */
    public Map<String, AdmittedProblemSnapshot> itemIdentities(AdmittedResultSnapshot result) {
        var ordinals = new HashMap<String, Integer>();
        var keys = new LinkedHashMap<String, AdmittedProblemSnapshot>();
        for (var problem : result.problems()) {
            // Proof from before 1.0 can hold a problem without a citation: with no key either, it has no identity.
            if (problem.candidate().citations().isEmpty()) {
                if (problem.candidate().key() != null)
                    keys.put("key:" + problem.candidate().key(), problem);
                continue;
            }
            var first = problem.candidate().citations().getFirst();
            String quote = normalize(first.quote());
            int ordinal = problem.candidate().key() == null ? ordinals.merge(quote, 1, Integer::sum) - 1 : 0;
            keys.put(
                    identity(
                            result.candidate().practiceId(),
                            result.candidate().itemId(),
                            problem.candidate(),
                            first.path(),
                            ordinal),
                    problem);
        }
        return keys;
    }

    public static String normalize(String quote) {
        return Arrays.stream(quote.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1))
                .map(line -> line.replaceAll("^[ \\t]+|[ \\t]+$", ""))
                .collect(Collectors.joining("\n"));
    }

    public String content(ProblemCandidate problem) {
        return content(problem, false);
    }

    /**
     * The content of an item review's problem, as {@link #content(ProblemCandidate)} gives it but without the cited
     * commit: every push moves the head that a citation names, and the problem's text and place may stay the same.
     */
    public String itemContent(ProblemCandidate problem) {
        return content(problem, true);
    }

    private String content(ProblemCandidate problem, boolean withoutCommit) {
        var body = json.createObjectNode();
        body.put("severity", problem.severity().name());
        body.put("summary", problem.summary());
        body.put("explanation", problem.explanation());
        body.set("nextStep", json.valueToTree(problem.nextStep()));
        body.set("basis", json.valueToTree(problem.basis()));
        var citations = body.putArray("citations");
        for (var c : problem.citations()) {
            var citation = json.valueToTree(c).deepCopy();
            if (citation instanceof ObjectNode object) {
                object.remove("startLine");
                object.remove("endLine");
                object.remove("verification");
                // The anchor names the version that the review read, which every later version changes.
                object.remove("anchor");
                if (withoutCommit) object.remove("commit");
            }
            citations.add(citation);
        }
        return sha256(json.writeValueAsString(canonical(body)));
    }

    public JsonNode canonical(JsonNode value) {
        if (value.isObject()) {
            Map<String, JsonNode> fields = new TreeMap<>();
            value.properties().forEach(e -> fields.put(e.getKey(), canonical(e.getValue())));
            var object = json.createObjectNode();
            fields.forEach(object::set);
            return object;
        }
        if (value.isArray()) {
            var array = json.createArrayNode();
            value.forEach(v -> array.add(canonical(v)));
            return array;
        }
        return value;
    }

    public static String sha256(String text) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    public static Comparison comparability(
            @Nullable Standard previous, Standard current, boolean previousListingComplete) {
        if (previous == null) return Comparison.FIRST_SCAN;
        if (!previous.selectorDigest().equals(current.selectorDigest())
                || previous.meaningKey() != current.meaningKey()) return Comparison.STANDARD_CHANGED;
        if (previous.epoch() != current.epoch() || !previous.modelDigest().equals(current.modelDigest()))
            return Comparison.METHOD_CHANGED;
        return previousListingComplete ? Comparison.COMPARABLE : Comparison.INCOMPLETE;
    }

    /**
     * Whether the problems of two reviews are matched. A changed method does not change what a problem is, so they are.
     * It proves no absence: a scan does not check that the quoted text is gone, and a model that finds less repairs
     * nothing.
     */
    public static boolean matches(Comparison comparison) {
        return comparison == Comparison.COMPARABLE || comparison == Comparison.METHOD_CHANGED;
    }

    public static boolean provesAbsence(
            ResultCandidate previous,
            ResultCandidate current,
            boolean comparable,
            boolean judged,
            boolean eitherMarked,
            boolean bothPermitted) {
        return comparable
                && judged
                && !eitherMarked
                && bothPermitted
                && !previous.itemVersion().equals(current.itemVersion())
                && previous.itemId() == current.itemId()
                && previous.practiceId() == current.practiceId()
                && (current.outcome() == ResultOutcome.MET || current.outcome() == ResultOutcome.NOT_MET)
                && current.coverage() instanceof HostCoverage host
                && previous.coverage() instanceof HostCoverage earlier
                && Objects.equals(earlier.workflows(), host.workflows())
                && ReuseCandidateQuery.trusted(host);
    }

    public record Standard(String selectorDigest, long meaningKey, String modelDigest, int epoch) {}
}
