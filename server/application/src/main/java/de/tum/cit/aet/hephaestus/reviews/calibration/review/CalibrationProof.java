package de.tum.cit.aet.hephaestus.reviews.calibration.review;

import de.tum.cit.aet.hephaestus.reviews.runtime.TrialHistory.Report;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Judge the whole set against the saved expectation. A missing sibling is never a gain. */
final class CalibrationProof {
    private CalibrationProof() {}

    static boolean passes(Report report, String expected) {
        return report.limits().isEmpty()
                && !report.outcomes().isEmpty()
                && report.outcomes().values().stream().allMatch(expected::equals);
    }

    static boolean repaired(Report original, Report fault, Report fresh, String expected) {
        return original.limits().isEmpty()
                && !original.outcomes().isEmpty()
                && !passes(original, expected)
                && !original.version().equals(fault.version())
                && original.caseId().equals(fault.caseId())
                && original.workflow().equals(fault.workflow())
                && original.outcomes().keySet().equals(fault.outcomes().keySet())
                && "full".equals(original.experiment().path("mode").asString(""))
                && "fault".equals(fault.experiment().path("mode").asString(""))
                && original.run()
                        .toString()
                        .equals(fault.experiment().path("sourceRun").asString(""))
                && fault.experiment().hasNonNull("originalOutput")
                && original.steps().stream()
                        .anyMatch(s -> "finished".equals(s.path("state").asString(""))
                                && s.path("detail").equals(fault.experiment().path("originalOutput"))
                                && s.path("path")
                                        .toString()
                                        .equals(fault.experiment().path("path").asString("")))
                && fault.steps().stream()
                        .anyMatch(s -> "reused".equals(s.path("state").asString(""))
                                && original.run()
                                        .toString()
                                        .equals(s.path("sourceRun").asString(""))
                                && s.path("sourcePath")
                                        .toString()
                                        .equals(fault.experiment().path("path").asString(""))
                                && s.path("detail").equals(fault.experiment().path("originalOutput")))
                && fault.caseId().equals(fresh.caseId())
                && fault.workflow().equals(fresh.workflow())
                && fault.version().equals(fresh.version())
                && fault.digest().equals(fresh.digest())
                && fault.outcomes().keySet().equals(fresh.outcomes().keySet())
                && fresh.createdAt().isAfter(fault.createdAt())
                && "full".equals(fresh.experiment().path("mode").asString(""))
                && fresh.steps().stream()
                        .noneMatch(s -> "reused".equals(s.path("state").asString("")))
                && passes(fault, expected)
                && passes(fresh, expected);
    }

    static boolean affordable(List<Report> reports, @Nullable BigDecimal cap) {
        if (cap == null || cap.signum() <= 0 || reports.isEmpty()) return false;
        BigDecimal total = BigDecimal.ZERO;
        for (var report : reports) {
            var cost = report.cost();
            if (cost == null || cost.signum() < 0) return false;
            total = total.add(cost);
        }
        return total.compareTo(cap) <= 0;
    }

    static boolean candidate(
            Report report,
            String workflow,
            String version,
            long revision,
            long draftRevision,
            @Nullable String base,
            Map<String, String> practices,
            String digest) {
        var spec = report.experiment();
        return workflow.equals(report.workflow())
                && version.equals(report.version())
                && digest.equals(report.digest())
                && spec.path("revision").asLong(-1) == revision
                && spec.path("draftRevision").asLong(-1) == draftRevision
                && Objects.equals(base, spec.path("base").asString(null))
                && spec.path("practices").isObject()
                && spec.path("practices").size() == practices.size()
                && practices.entrySet().stream()
                        .allMatch(p -> p.getValue()
                                .equals(spec.path("practices").path(p.getKey()).asString("")))
                && practices.containsValue(spec.path("practiceVersion").asString(""));
    }
}
