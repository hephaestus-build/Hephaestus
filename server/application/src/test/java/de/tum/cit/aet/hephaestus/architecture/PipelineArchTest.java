package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaCodeUnitAccess;
import com.tngtech.archunit.core.domain.JavaConstructor;
import com.tngtech.archunit.lang.ArchRule;
import de.tum.cit.aet.hephaestus.reviews.agent.adapter.ReviewJobService;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.practices.model.Result;
import de.tum.cit.aet.hephaestus.reviews.practices.result.ResultAdmissionWriter;
import de.tum.cit.aet.hephaestus.reviews.practices.result.ResultClaimWriter;
import de.tum.cit.aet.hephaestus.reviews.practices.result.ResultStoreService;
import de.tum.cit.aet.hephaestus.reviews.practices.review.admission.ReviewOutputService;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultStore;
import java.util.Set;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/**
 * The review pipeline has one way to start a review and one way to write a result (ADR 0063: one seal). A second
 * creator of review jobs skips selection and its recorded reasons. A second writer of result rows skips admission, so
 * a claim about someone's work could reach them unadmitted.
 */
class PipelineArchTest extends HephaestusArchitectureTest {

    @Test
    void shouldCreateAReviewJobOnlyInTheReviewQueue() {
        onlyCaller(ReviewJob.class, Set.of(JavaConstructor.CONSTRUCTOR_NAME), ReviewJobService.class, ReviewJob.class)
                .because("ReviewJobService is the review queue: selection, its reasons and the run start there")
                .check(classes);
    }

    @Test
    void shouldWriteAResultOnlyThroughTheSeal() {
        onlyCaller(
                        Result.class,
                        Set.of(JavaConstructor.CONSTRUCTOR_NAME, "builder"),
                        ResultClaimWriter.class,
                        Result.class)
                .because("ResultClaimWriter writes the result row that admission accepted")
                .check(classes);
        onlyCaller(ResultClaimWriter.class, Set.of("write"), ResultAdmissionWriter.class, ResultClaimWriter.class)
                .because("admission decides each candidate before a row exists")
                .check(classes);
        onlyCaller(
                        ResultAdmissionWriter.class,
                        Set.of("admitLocked"),
                        ResultStoreService.class,
                        ResultAdmissionWriter.class)
                .because("the result store takes the review's lock before admission")
                .check(classes);
        onlyCaller(
                        ResultStore.class,
                        Set.of("admit"),
                        ReviewOutputService.class,
                        ResultStore.class,
                        ResultStoreService.class)
                .because("the seal is the one step that admits a review's results (ADR 0063)")
                .check(classes);
    }

    @Test
    void shouldRefuseASecondCallerOfAGuardedStep() {
        var report = onlyCaller(ReviewJob.class, Set.of(JavaConstructor.CONSTRUCTOR_NAME), ReviewJobService.class)
                .evaluate(classesWithTests)
                .getFailureReport()
                .getDetails();
        assertThat(report)
                .anySatisfy(detail -> assertThat(detail).contains(SecondQueue.class.getName() + ".start("))
                .anySatisfy(detail -> assertThat(detail).contains(SecondQueue.class.getName() + ".deferred("))
                .noneSatisfy(detail -> assertThat(detail).contains(ReviewJobService.class.getSimpleName() + "."));
    }

    /** No class outside {@code allowed} calls one of {@code names} on {@code owner}. */
    private static ArchRule onlyCaller(Class<?> owner, Set<String> names, Class<?>... allowed) {
        DescribedPredicate<JavaAccess<?>> guarded = DescribedPredicate.describe(
                owner.getSimpleName() + "." + String.join(" or ", names),
                call -> call instanceof JavaCodeUnitAccess<?>
                        && call.getTargetOwner().isEquivalentTo(owner)
                        && names.contains(call.getName()));
        return noClasses().that().doNotBelongToAnyOf(allowed).should().accessTargetWhere(guarded);
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class SecondQueue {
        Supplier<ReviewJob> deferred() {
            return ReviewJob::new;
        }

        ReviewJob start() {
            return new ReviewJob();
        }
    }
}
