package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.platform.testmode.ConditionalOnEvaluation;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationClockStep;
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
