package de.tum.cit.aet.hephaestus.operations.practices.research;

import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import java.io.Serial;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * A research release with fewer participants than the floor (ADR 0141 decision 2). Nothing was released or recorded.
 * The problem names the floor, never the number of participants: a count of fewer than 5 people must not leave the
 * server (ADR 0125 decision 14).
 */
class ResearchTooFewParticipantsException extends ErrorResponseException {
    @Serial
    private static final long serialVersionUID = 1L;

    ResearchTooFewParticipantsException(int minPeople) {
        super(HttpStatus.UNPROCESSABLE_CONTENT, problem(minPeople), null);
    }

    private static ProblemDetail problem(int minPeople) {
        var problem = ProblemType.RESEARCH_TOO_FEW_PARTICIPANTS.problem(
                HttpStatus.UNPROCESSABLE_CONTENT,
                "We could not export the dataset",
                "After every filter, it would have fewer than " + minPeople
                        + " participants. A research dataset needs at least " + minPeople
                        + " participants, so nothing was exported.");
        problem.setProperty("minPeople", minPeople);
        return problem;
    }
}
