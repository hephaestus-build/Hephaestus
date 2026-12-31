package de.tum.cit.aet.hephaestus.reviews.calibration.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.calibration.review.dto.CalibrationDTO;
import de.tum.cit.aet.hephaestus.reviews.calibration.review.dto.CalibrationDTO.CalibrationSessionViewDTO;
import de.tum.cit.aet.hephaestus.reviews.runtime.TrialHistory;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** What an admin does with their own calibration sessions. Each session can work on one test case. */
@Service
@ConditionalOnServerRole
@ConditionalOnAgentRuntime
@RequiredArgsConstructor
public class CalibrationSessionOperations {
    private final CalibrationOperations calibration;
    private final CalibrationSessions sessions;
    private final TrialHistory history;

    public CalibrationSessionViewDTO open(long ws, long account, CalibrationDTO.OpenDTO body) {
        calibration.authorize(ws, account, body, true);
        if (body.caseId() != null) calibration.requireOpen(ws, body.caseId());
        if (body.sourceRun() != null)
            calibration.requireOpen(
                    ws, history.read(ws, account, body.sourceRun()).caseId());
        return sessions.open(ws, account, body);
    }

    public CalibrationSessionViewDTO session(long ws, long account, CalibrationDTO.SessionDTO body) {
        calibration.authorize(ws, account, body, false);
        return shown(ws, sessions.view(ws, account, body.sessionId()));
    }

    public CalibrationSessionViewDTO steer(long ws, long account, CalibrationDTO.SteerDTO body) {
        calibration.authorize(ws, account, body, true);
        requireOpenSession(ws, account, body.sessionId());
        return sessions.event(ws, account, body.sessionId(), "say", body.text(), body.requestKey());
    }

    public CalibrationSessionViewDTO stop(long ws, long account, CalibrationDTO.SessionDTO body) {
        calibration.authorize(ws, account, body, false);
        return shown(ws, sessions.event(ws, account, body.sessionId(), "stop", null, UUID.randomUUID()));
    }

    public CalibrationSessionViewDTO resume(long ws, long account, CalibrationDTO.SessionDTO body) {
        calibration.authorize(ws, account, body, true);
        requireOpenSession(ws, account, body.sessionId());
        return sessions.event(ws, account, body.sessionId(), "resume", null, UUID.randomUUID());
    }

    private void requireOpenSession(long ws, long account, UUID session) {
        sessions.savedCase(ws, account, session).ifPresent(saved -> calibration.requireOpen(ws, saved));
    }

    /** The messages can quote the work. Who cannot open it now can still stop the session. */
    private CalibrationSessionViewDTO shown(long ws, CalibrationSessionViewDTO view) {
        var saved = view.caseId();
        if (saved == null || calibration.openable(ws, List.of(saved)).contains(saved)) return view;
        return new CalibrationSessionViewDTO(
                view.sessionId(), view.workflow(), saved, view.sourceRun(), view.state(), view.position(), List.of());
    }
}
