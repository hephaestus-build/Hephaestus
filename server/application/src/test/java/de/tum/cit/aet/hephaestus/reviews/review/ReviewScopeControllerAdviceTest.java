package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.review.PracticeReviewPreconditionRequiredException;
import de.tum.cit.aet.hephaestus.workspaces.review.StalePracticeReviewSettingsException;
import org.junit.jupiter.api.Test;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

class ReviewScopeControllerAdviceTest extends BaseUnitTest {

    private final ReviewScopeControllerAdvice advice = new ReviewScopeControllerAdvice();

    @Test
    void shouldAnswerBadRequestWithTheScopeMessageWhenTheScopeIsInvalid() {
        ProblemDetail problem =
                advice.handleInvalidReviewScope(new InvalidReviewScopeException("Base branch pattern is not valid"));

        assertThat(problem.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(problem.getTitle()).isEqualTo("We could not save the review scope");
        assertThat(problem.getDetail()).isEqualTo("Base branch pattern is not valid");
    }

    @Test
    void shouldAnswerTheFallbackDetailWhenTheMessageIsBlank() {
        ProblemDetail problem = advice.handleInvalidReviewScope(new InvalidReviewScopeException(" "));

        assertThat(problem.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(problem.getDetail()).isEqualTo("The practice request could not be processed.");
    }

    @Test
    void shouldAnswerConflictWhenTheSettingsChangedAfterTheyWereLoaded() {
        ProblemDetail problem = advice.handleStaleReviewSettings(new StalePracticeReviewSettingsException());

        assertThat(problem.getStatus()).isEqualTo(HttpStatus.CONFLICT.value());
        assertThat(problem.getTitle()).isEqualTo("Practice review settings changed");
        assertThat(problem.getDetail())
                .isEqualTo("The practice review settings changed after you loaded them. Reload and try again.");
    }

    @Test
    void shouldAnswerPreconditionRequiredWhenTheVersionIsMissing() {
        ProblemDetail problem =
                advice.handleReviewPreconditionRequired(new PracticeReviewPreconditionRequiredException());

        assertThat(problem.getStatus()).isEqualTo(HttpStatus.PRECONDITION_REQUIRED.value());
        assertThat(problem.getTitle()).isEqualTo("Practice review settings version required");
        assertThat(problem.getDetail())
                .isEqualTo("The If-Match header must contain the current ETag of the practice review settings.");
    }

    @Test
    void shouldRunBeforeTheGlobalAdviceWhenBothCouldAnswer() {
        Order order = ReviewScopeControllerAdvice.class.getAnnotation(Order.class);

        assertThat(order).isNotNull();
        assertThat(order.value()).isEqualTo(Ordered.HIGHEST_PRECEDENCE);
    }
}
