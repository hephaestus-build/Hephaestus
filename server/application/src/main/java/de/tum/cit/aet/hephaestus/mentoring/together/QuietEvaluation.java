package de.tum.cit.aet.hephaestus.mentoring.together;

import de.tum.cit.aet.hephaestus.platform.evaluation.ConditionalOnEvaluation;
import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationClockStep;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnEvaluation
@RequiredArgsConstructor
class QuietEvaluation implements EvaluationClockStep {
    private final QuietClock quiet;
    private final SessionMoments sessions;

    @Override
    public void advance(Instant now) {
        quiet.end(now);
        sessions.advance(now);
    }
}
