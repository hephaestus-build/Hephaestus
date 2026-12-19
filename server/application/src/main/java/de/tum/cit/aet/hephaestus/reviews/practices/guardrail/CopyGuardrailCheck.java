package de.tum.cit.aet.hephaestus.reviews.practices.guardrail;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.practices.metrics.PracticeMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * The guardrails as the composer calls them: {@link Guardrails#check}, counted by its outcome. The count is the only
 * thing it writes.
 */
@Component
@ConditionalOnServerRole
public class CopyGuardrailCheck {
    private final Counter passed;
    private final Map<GuardrailRefusal.Check, Counter> refused = new EnumMap<>(GuardrailRefusal.Check.class);

    /** Every outcome is registered at start, so the first refusal raises its count from zero and a rule sees it. */
    public CopyGuardrailCheck(MeterRegistry meters) {
        this.passed = counter(meters, "passed");
        for (var check : GuardrailRefusal.Check.values())
            refused.put(check, counter(meters, check.name().toLowerCase(Locale.ROOT)));
    }

    public Guardrails.Verdict check(WorkCopyFacts facts, ComposedCopy copy) {
        var verdict = Guardrails.check(facts, copy);
        switch (verdict) {
            case Guardrails.Verdict.Passed ignored -> passed.increment();
            case Guardrails.Verdict.Refused refusal ->
                Objects.requireNonNull(refused.get(refusal.refusal().reason().check()))
                        .increment();
        }
        return verdict;
    }

    private static Counter counter(MeterRegistry meters, String outcome) {
        return Counter.builder(PracticeMetrics.COPY_GUARDRAIL_CHECKS)
                .description("Guardrail checks of a copy on the work, by the guardrail that refused it or passed")
                .tag("outcome", outcome)
                .register(meters);
    }
}
