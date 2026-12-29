package de.tum.cit.aet.hephaestus.reviews.review.report;

import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedProblemSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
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
import java.util.TreeMap;
import java.util.stream.Collectors;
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

    private String identity(long practiceId, long itemId, ProblemCandidate problem, int ordinal) {
        if (problem.key() != null) return "key:" + problem.key();
        var primary = problem.citations().getFirst();
        return "scheme-1:"
                + sha256(json.writeValueAsString(List.of(
                        1,
                        Long.toString(practiceId),
                        Long.toString(itemId),
                        primary.sourceKind().value(),
                        normalize(primary.quote()),
                        ordinal)));
    }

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
                            result.candidate().practiceId(), result.candidate().itemId(), problem.candidate(), ordinal),
                    problem);
        }
        return keys;
    }

    public static String normalize(String quote) {
        return Arrays.stream(quote.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1))
                .map(line -> line.replaceAll("^[ \\t]+|[ \\t]+$", ""))
                .collect(Collectors.joining("\n"));
    }

    public String itemContent(ProblemCandidate problem) {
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
                object.remove("commit");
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

    public static boolean provesAbsence(ResultCandidate previous, ResultCandidate current) {
        return !previous.itemVersion().equals(current.itemVersion())
                && previous.itemId() == current.itemId()
                && previous.practiceId() == current.practiceId()
                && (current.outcome() == ResultOutcome.MET || current.outcome() == ResultOutcome.NOT_MET);
    }
}
