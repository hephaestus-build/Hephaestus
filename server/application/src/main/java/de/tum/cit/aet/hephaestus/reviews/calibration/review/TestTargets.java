package de.tum.cit.aet.hephaestus.reviews.calibration.review;

import de.tum.cit.aet.hephaestus.reviews.calibration.cases.Expectations;
import de.tum.cit.aet.hephaestus.reviews.calibration.review.dto.CalibrationDTO.AboutDTO;
import de.tum.cit.aet.hephaestus.reviews.runtime.TrialHistory.Report;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;
import org.jspecify.annotations.Nullable;

/** The targets of two tests of one practice on one case, and the expectation that each target is read against. */
final class TestTargets {
    private TestTargets() {}

    /** @param key the target as a test report names it: practice version, role and account */
    record Target(@Nullable String key, @Nullable AboutDTO about) {
        @Nullable
        String outcome(@Nullable Report report) {
            return report == null || key == null ? null : report.outcomes().get(key);
        }

        @Nullable
        String summary(@Nullable Report report) {
            return report == null || key == null ? null : report.summaries().get(key);
        }
    }

    /** Each target that either test names. Without a result on either side, one row stands for the work. */
    static List<Target> of(@Nullable Report before, @Nullable Report after) {
        var keys = new TreeSet<String>();
        if (before != null) keys.addAll(before.outcomes().keySet());
        if (after != null) keys.addAll(after.outcomes().keySet());
        if (keys.isEmpty()) return List.of(new Target(null, null));
        return keys.stream().map(key -> new Target(key, about(key))).toList();
    }

    private static @Nullable AboutDTO about(String key) {
        var parts = key.split("/", 3);
        if (parts.length != 3 || !parts[2].matches("[1-9][0-9]{0,17}") || parts[1].equals("null")) return null;
        return new AboutDTO(parts[2], parts[1]);
    }

    /**
     * The expectation about the same contribution. Without one, the expectation about the work holds for every
     * target of the practice.
     */
    static Expectations.@Nullable Expectation expectation(List<Expectations.Expectation> ofPractice, Target target) {
        var about = target.about();
        Expectations.Expectation work = null;
        for (var e : ofPractice) {
            var key = e.key();
            if (key.aboutWork()) work = e;
            else if (about != null
                    && Objects.equals(Long.toString(Objects.requireNonNull(key.aboutAccountId())), about.account())
                    && Objects.equals(key.aboutRole(), about.role())) return e;
        }
        return work;
    }
}
