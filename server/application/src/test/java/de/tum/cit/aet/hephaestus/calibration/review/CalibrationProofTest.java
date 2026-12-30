package de.tum.cit.aet.hephaestus.calibration.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.runtime.TrialHistory.Report;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class CalibrationProofTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final UUID saved = UUID.randomUUID();
    private final UUID initial = UUID.randomUUID();
    private final Map<String, String> passing = Map.of("left", "MET", "right", "MET");
    private final Map<String, String> failing = Map.of("left", "NOT_MET", "right", "MET");
    private final Map<String, String> practices = Map.of("example", "7");
    private final JsonNode detail = JSON.valueToTree(Map.of("id", "output", "digest", "sha"));

    private Report report(int n, Map<String, String> results, @Nullable BigDecimal cost, List<String> limits) {
        var spec = JSON.createObjectNode()
                .put("mode", n == 1 ? "fault" : "full")
                .put("revision", 1)
                .put("draftRevision", 3)
                .put("practiceVersion", "7")
                .put("base", "1");
        spec.set("practices", JSON.valueToTree(practices));
        var step = JSON.createObjectNode().put("state", n == 1 ? "reused" : "finished");
        step.putArray("path").add("check");
        step.set("detail", detail);
        if (n == 1) {
            step.put("sourceRun", initial.toString());
            step.putArray("sourcePath").add("check");
            spec.put("sourceRun", initial.toString())
                    .put("path", step.path("path").toString());
            spec.set("originalOutput", detail);
        }
        return new Report(
                UUID.randomUUID(),
                n == 0 ? initial : UUID.randomUUID(),
                saved,
                Instant.EPOCH.plusSeconds(n),
                "demo",
                n == 0 ? "1" : "2",
                "digest",
                spec,
                "COMPLETE",
                results,
                Map.of(),
                List.of(step),
                limits,
                cost);
    }

    @Test
    void shouldRequireTheOriginalFaultAndAFreshFullResultForEverySibling() {
        var original = report(0, failing, null, List.of());
        var fault = report(1, passing, null, List.of());
        var full = report(2, passing, null, List.of());
        assertThat(CalibrationProof.repaired(original, fault, full, "MET")).isTrue();
        assertThat(CalibrationProof.repaired(report(0, passing, null, List.of()), fault, full, "MET"))
                .isFalse();
        assertThat(CalibrationProof.repaired(original, report(1, failing, null, List.of()), full, "MET"))
                .isFalse();
        assertThat(CalibrationProof.repaired(original, fault, report(2, Map.of("left", "MET"), null, List.of()), "MET"))
                .isFalse();
        assertThat(CalibrationProof.repaired(
                        original, fault, report(2, passing, null, List.of("OMITTED_EVIDENCE")), "MET"))
                .isFalse();
        assertThat(CalibrationProof.repaired(original, fault, fault, "MET")).isFalse();
        ((tools.jackson.databind.node.ObjectNode) fault.steps().getFirst())
                .putArray("sourcePath")
                .add("other");
        assertThat(CalibrationProof.repaired(original, fault, full, "MET")).isFalse();
    }

    @Test
    void shouldBindAutomaticAdoptionToTheExactSettingDraftPracticeAndCost() {
        var full = report(2, passing, BigDecimal.ONE, List.of());
        assertThat(CalibrationProof.candidate(full, "demo", "2", 1, 3, "1", practices, "digest"))
                .isTrue();
        assertThat(CalibrationProof.candidate(full, "demo", "2", 2, 3, "1", practices, "digest"))
                .isFalse();
        assertThat(CalibrationProof.candidate(full, "demo", "2", 1, 4, "1", practices, "digest"))
                .isFalse();
        assertThat(CalibrationProof.candidate(full, "demo", "2", 1, 3, null, practices, "digest"))
                .isFalse();
        assertThat(CalibrationProof.candidate(full, "demo", "2", 1, 3, "1", Map.of("other", "7"), "digest"))
                .isFalse();
        assertThat(CalibrationProof.candidate(full, "demo", "2", 1, 3, "1", practices, "other"))
                .isFalse();
        assertThat(CalibrationProof.affordable(List.of(full), BigDecimal.ONE)).isTrue();
        assertThat(CalibrationProof.affordable(List.of(full, full), BigDecimal.ONE))
                .isFalse();
        assertThat(CalibrationProof.affordable(List.of(report(2, passing, null, List.of())), BigDecimal.ONE))
                .isFalse();
    }

    @Test
    void shouldRejectMissingOrOverlappingMatchesBeforeWriting() {
        assertThat(CalibrationOperations.replace("abc", "b", "")).isEqualTo("ac");
        for (String find : List.of("", "bb", "aa")) {
            assertThatThrownBy(() -> CalibrationOperations.replace("aaa", find, "b"))
                    .isInstanceOf(InvalidInputException.class);
        }
    }
}
