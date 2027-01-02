package de.tum.cit.aet.hephaestus.reviews.triggers;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.requests.InvalidReviewScopeException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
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
    void shouldRunBeforeTheGlobalAdviceWhenBothCouldAnswer() {
        Order order = ReviewScopeControllerAdvice.class.getAnnotation(Order.class);

        assertThat(order).isNotNull();
        assertThat(order.value()).isEqualTo(Ordered.HIGHEST_PRECEDENCE);
    }
}
