package de.tum.cit.aet.hephaestus.mentor.guardrail;

import de.tum.cit.aet.hephaestus.mentor.metrics.GuardrailCounts;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * The guardrails as the composer calls them: {@link Guardrails#check}, counted by its outcome. The count is the only
 * thing it writes.
 */
@Component
@ConditionalOnServerRole
public class CopyGuardrailCheck {
    private final GuardrailCounts counts;

    public CopyGuardrailCheck(MeterRegistry meters) {
        this.counts = new GuardrailCounts(meters);
    }

    public Guardrails.Verdict check(WorkCopyFacts facts, ComposedCopy copy) {
        var verdict = Guardrails.check(facts, copy);
        switch (verdict) {
            case Guardrails.Verdict.Passed ignored -> counts.passed();
            case Guardrails.Verdict.Refused refusal ->
                counts.refused(refusal.refusal().reason().check());
        }
        return verdict;
    }
}
