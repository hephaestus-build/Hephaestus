package de.tum.cit.aet.hephaestus.integration.submission;

import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import java.io.Serial;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * A default project end that would end submitted work earlier than planned, sent without confirmation. Nothing changed.
 */
class TeamWorkRetentionShortensException extends ErrorResponseException {
    @Serial
    private static final long serialVersionUID = 1L;

    TeamWorkRetentionShortensException(long versionsShortened, long versionsEndedNow, Instant keepUntil) {
        super(HttpStatus.CONFLICT, problem(versionsShortened, versionsEndedNow, keepUntil), null);
    }

    private static ProblemDetail problem(long versionsShortened, long versionsEndedNow, Instant keepUntil) {
        var problem = ProblemType.RETENTION_SHORTENS.problem(
                HttpStatus.CONFLICT,
                "Work would end earlier",
                "This default project end ends " + versionsShortened + " submitted versions earlier than planned, "
                        + versionsEndedNow + " of them at once. This cannot be undone. Send it again with confirm to"
                        + " apply it.");
        problem.setProperty("versionsShortened", versionsShortened);
        problem.setProperty("versionsEndedNow", versionsEndedNow);
        problem.setProperty("keepUntil", keepUntil);
        return problem;
    }
}
