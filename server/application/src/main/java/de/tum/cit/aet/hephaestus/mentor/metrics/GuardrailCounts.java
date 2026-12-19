package de.tum.cit.aet.hephaestus.mentor.metrics;

import de.tum.cit.aet.hephaestus.mentor.guardrail.GuardrailRefusal;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Counts each guardrail check of a copy on the work by its outcome. Every outcome is bound when it is built, so the
 * first refusal raises its count from zero and a rule sees it. It is apart from {@link MentorCounts}, whose other codes
 * reach the mentor's runtime: the guardrails may not.
 */
public final class GuardrailCounts {
    private final Map<GuardrailRefusal.Check, Counter> refused = new EnumMap<>(GuardrailRefusal.Check.class);
    private final Counter passed;

    public GuardrailCounts(MeterRegistry registry) {
        var description = "Guardrail checks of a copy on the work, by the guardrail that refused it or passed";
        this.passed = Counter.builder(MentorMetrics.COPY_GUARDRAIL_CHECKS)
                .description(description)
                .tag("outcome", "passed")
                .register(registry);
        for (var check : GuardrailRefusal.Check.values())
            refused.put(
                    check,
                    Counter.builder(MentorMetrics.COPY_GUARDRAIL_CHECKS)
                            .description(description)
                            .tag("outcome", check.name().toLowerCase(Locale.ROOT))
                            .register(registry));
    }

    public void passed() {
        passed.increment();
    }

    public void refused(GuardrailRefusal.Check check) {
        Objects.requireNonNull(refused.get(check)).increment();
    }
}
