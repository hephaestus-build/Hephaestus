package de.tum.cit.aet.hephaestus.work.submission;

import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.work.submission.dto.TeamWorkShorteningDTO;
import java.io.Serial;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** A team work end that ends work earlier than planned, sent without the current values. Nothing changed. */
class TeamWorkRetentionShortensException extends ErrorResponseException {
    @Serial
    private static final long serialVersionUID = 1L;

    TeamWorkRetentionShortensException(TeamWorkShorteningDTO shortening) {
        super(HttpStatus.CONFLICT, problem(shortening), null);
    }

    private static ProblemDetail problem(TeamWorkShorteningDTO shortening) {
        var problem = ProblemType.RETENTION_SHORTENS.problem(
                HttpStatus.CONFLICT,
                "Work would end earlier",
                "This end ends " + shortening.versionsShortened() + " submitted versions earlier than planned, "
                        + shortening.versionsEndedNow() + " of them at once. This cannot be undone. To apply it, send"
                        + " it again with these values in confirm.");
        problem.setProperty("versionsShortened", shortening.versionsShortened());
        problem.setProperty("versionsEndedNow", shortening.versionsEndedNow());
        problem.setProperty("keepUntil", shortening.keepUntil());
        return problem;
    }
}
