package de.tum.cit.aet.hephaestus.evaluation.studies;

import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import java.io.Serial;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * A research release with fewer participants than the floor (ADR 0141 decision 2). Nothing was released or recorded.
 * The problem names the floor and how many participants there are.
 */
class ResearchTooFewParticipantsException extends ErrorResponseException {
    @Serial
    private static final long serialVersionUID = 1L;

    ResearchTooFewParticipantsException(int people, int minPeople) {
        super(HttpStatus.UNPROCESSABLE_CONTENT, problem(people, minPeople), null);
    }

    private static ProblemDetail problem(int people, int minPeople) {
        var problem = ProblemType.RESEARCH_TOO_FEW_PARTICIPANTS.problem(
                HttpStatus.UNPROCESSABLE_CONTENT,
                "We could not export the dataset",
                "After every filter, it has " + people + " of " + minPeople
                        + " participants that a research dataset needs, so nothing was exported.");
        problem.setProperty("people", people);
        problem.setProperty("minPeople", minPeople);
        return problem;
    }
}
