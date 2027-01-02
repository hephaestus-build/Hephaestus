package de.tum.cit.aet.hephaestus.reviews.findings.report;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProblemCandidate;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
public class ProblemComparison {
    private final JsonMapper json;

    public ProblemComparison(JsonMapper json) {
        this.json = json;
    }

    public String identity(long practiceId, long itemId, ProblemCandidate problem, int ordinal) {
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

    /**
     * The key of each problem of an answer, by the problem's position: what makes it the same problem at the next
     * revision. The workflow's own key comes first, then the first quote. A problem without either is known by its
     * statement. Two problems with one quote or one statement differ by their order.
     */
    public Map<Integer, String> keys(CheckCandidate answer) {
        var ordinals = new HashMap<String, Integer>();
        var keys = new LinkedHashMap<Integer, String>();
        for (var problem : answer.problems().stream()
                .sorted(Comparator.comparingInt(ProblemCandidate::position))
                .toList()) {
            if (problem.key() != null || !problem.citations().isEmpty()) {
                int ordinal = problem.key() != null
                        ? 0
                        : ordinals.merge(
                                        normalize(problem.citations().getFirst().quote()), 1, Integer::sum)
                                - 1;
                keys.put(problem.position(), identity(answer.practiceId(), answer.itemId(), problem, ordinal));
                continue;
            }
            var statement = normalize(problem.summary());
            keys.put(
                    problem.position(),
                    "statement-1:"
                            + sha256(json.writeValueAsString(List.of(
                                    Long.toString(answer.practiceId()),
                                    Long.toString(answer.itemId()),
                                    statement,
                                    ordinals.merge("statement:" + statement, 1, Integer::sum) - 1))));
        }
        return keys;
    }

    public static String normalize(String quote) {
        return Arrays.stream(quote.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1))
                .map(line -> line.replaceAll("^[ \\t]+|[ \\t]+$", ""))
                .collect(Collectors.joining("\n"));
    }

    public static String sha256(String text) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
