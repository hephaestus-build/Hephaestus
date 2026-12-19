package de.tum.cit.aet.hephaestus.mentor.practices.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.core.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewFeedbackCounts;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewFeedbackTabCount;
import de.tum.cit.aet.hephaestus.reviews.practices.reviewoutput.ReviewResultQueryService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class ReviewFeedbackCountsWiringTest extends BaseUnitTest {

    /**
     * The beans on the path from the review result list to the feedback reads. FeedbackBasisRead reads results through
     * ReviewResultQueryService, so a count port that needed FeedbackReadService would close a constructor cycle.
     */
    private static final List<Class<?>> PATH = List.of(
            ReviewResultQueryService.class,
            ReviewFeedbackCountsAdapter.class,
            ReviewFeedbackTabCountAdapter.class,
            FeedbackReadService.class,
            FeedbackBasisRead.class,
            FeedbackListReadQuery.class);

    @Test
    void shouldStartTheReviewPageCountsAndTheFeedbackReadsWithoutAConstructorCycle() {
        var context = new ApplicationContextRunner()
                .withAllowCircularReferences(false)
                .withUserConfiguration(PATH.toArray(Class<?>[]::new))
                .withInitializer(app ->
                        leaves().forEach(type -> app.getBeanFactory().registerSingleton(type.getName(), mock(type))));
        for (var role : RuntimeRole.values()) {
            context = context.withPropertyValues(role.property() + "=" + (role == RuntimeRole.SERVER));
        }
        context.run(app -> {
            assertThat(app).hasNotFailed();
            assertThat(app).hasSingleBean(ReviewFeedbackCounts.class);
            assertThat(app).hasSingleBean(ReviewFeedbackTabCount.class);
        });
    }

    /** Every constructor dependency of the path that the path does not provide itself. */
    private static Set<Class<?>> leaves() {
        var leaves = new LinkedHashSet<Class<?>>();
        for (var type : PATH) {
            Arrays.stream(type.getDeclaredConstructors()[0].getParameterTypes())
                    .filter(parameter -> PATH.stream().noneMatch(parameter::isAssignableFrom))
                    .forEach(leaves::add);
        }
        return leaves;
    }
}
