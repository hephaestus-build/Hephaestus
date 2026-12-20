package de.tum.cit.aet.hephaestus.reviews.agent.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJobStateConflictException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class ReviewControllerAdviceTest extends BaseUnitTest {
    private final ReviewControllerAdvice advice = new ReviewControllerAdvice();

    @Test
    void jobStateConflictUsesSurfaceNeutralProblemDetail() {
        var problem =
                advice.handleAgentJobStateConflict(new ReviewJobStateConflictException("Job is already COMPLETED"));

        assertThat(problem.getStatus()).isEqualTo(HttpStatus.CONFLICT.value());
        assertThat(problem.getType()).isEqualTo(ProblemType.AGENT_JOB_STATE_CONFLICT.uri());
        assertThat(problem.getTitle()).isEqualTo("Agent job state conflict");
        assertThat(problem.getDetail()).isEqualTo("Job is already COMPLETED");
    }

    @Test
    void aBlankMessageFallsBackToAGenericDetail() {
        // ProblemDetail.detail must never be blank: the UI renders it verbatim.
        var problem = advice.handleAgentJobStateConflict(new ReviewJobStateConflictException(" "));

        assertThat(problem.getDetail()).isEqualTo("The server could not process this request.");
    }
}
