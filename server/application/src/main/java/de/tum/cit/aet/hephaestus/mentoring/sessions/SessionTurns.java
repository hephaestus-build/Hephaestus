package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.MentoringEventMetrics;
import de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.MentoringLog;
import de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.MentoringLogEvent;
import de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.MentoringLogField;
import de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.MentoringLogKey;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** What the operator learns about the turns of the sessions: how many ended, and which workspace has one that failed. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
class SessionTurns {
    private static final MentoringLog LOG = MentoringLog.of(SessionTurns.class);

    private final MentoringEventMetrics counts;

    SessionTurns(MeterRegistry registry) {
        counts = new MentoringEventMetrics(registry);
    }

    void ended(long workspace, String session, String end) {
        boolean personal = session.startsWith("personal:");
        var event = switch (end) {
            case "decided" ->
                personal ? MentoringLogEvent.PERSONAL_TURN_DECIDED : MentoringLogEvent.SHARED_TURN_DECIDED;
            case "failed" -> personal ? MentoringLogEvent.PERSONAL_TURN_FAILED : MentoringLogEvent.SHARED_TURN_FAILED;
            case "limited" ->
                personal ? MentoringLogEvent.PERSONAL_TURN_LIMITED : MentoringLogEvent.SHARED_TURN_LIMITED;
            default -> throw new IllegalArgumentException("invalid");
        };
        counts.count(event);
        if (!end.equals("decided")) LOG.warn(event, MentoringLogField.of(MentoringLogKey.WORKSPACE_ID, workspace));
    }
}
