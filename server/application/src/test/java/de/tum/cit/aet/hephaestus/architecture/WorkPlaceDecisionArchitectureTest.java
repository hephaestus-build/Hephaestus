package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * A work copy reaches the work only through a recorded mentor decision (ADR 0160, amendment of 2026-12-08, item 4).
 * The mentor's commit is the one caller of {@link OnWorkFeedback#submit}, whose service is the one caller of the
 * sealed package's preparation, and the mentor's runner the one caller that starts the work-place composer's session. The seal and result admission use neither port, so no seal can fall back to
 * a direct composition.
 */
class WorkPlaceDecisionArchitectureTest extends HephaestusArchitectureTest {
    private static final String RUNTIME = BASE_PACKAGE + ".mentor.runtime.";

    private static final String COMPOSER = BASE_PACKAGE + ".mentor.agent.composer";

    private static final String DELIVERY = BASE_PACKAGE + ".mentor.practices.feedback.";

    /** The work-place composer itself, package-private beside its adapter. */
    private static final String WORK_PLACE_COMPOSER = COMPOSER + ".WorkPlaceComposer";

    /** The mentor's commit: it submits the checked feedback inside the transaction that records the decision. */
    private static final String DECISION = RUNTIME + "ReviewKindRules";

    /** The mentor's admission of work feedback: the one caller of the sealed package's preparation. */
    private static final String ADMISSION = DELIVERY + "OnWorkFeedbackService";

    private static final String PREPARATION = DELIVERY + "FeedbackPreparationStore";

    /** The mentor's runner: it reads the work place, calls the model and has the answer checked. */
    private static final String RUNNER = RUNTIME + "MentorReviewRunner";

    /** The seal, result admission and the review job's lifecycle. */
    private static final DescribedPredicate<JavaClass> SEAL_OR_ADMISSION = resideInAnyPackage(
            BASE_PACKAGE + ".[mentor.agent.handler|reviews.agent.handler]..",
            BASE_PACKAGE + ".[agentruns.job|mentor.agent.job|reviews.agent.job]..",
            BASE_PACKAGE + ".reviews.practices.review.admission..");

    @Test
    void shouldLetOnlyTheMentorsDecisionSubmitFeedbackForTheWork() {
        submitOnlyThroughTheDecision().check(classes);
    }

    @Test
    void shouldLetOnlyTheMentorsAdmissionPrepareASealedReviewsPackage() {
        noClasses()
                .that(DescribedPredicate.describe(
                        "are not the mentor's admission of work feedback", type -> !named(type, ADMISSION)))
                .should()
                .callMethodWhere(DescribedPredicate.describe(
                        "calls FeedbackPreparationStore.prepareSealed",
                        (JavaMethodCall call) -> call.getTargetOwner().getName().equals(PREPARATION)
                                && call.getName().equals("prepareSealed")))
                .because("a sealed review's package is prepared only inside the mentor's recorded decision")
                .check(classes);
    }

    @Test
    void shouldLetOnlyTheMentorsRunnerStartTheWorkPlaceComposer() {
        startOnlyThroughTheRunner().check(classes);
        composerOnlyThroughItsAdapter().check(classes);
    }

    @Test
    void shouldKeepTheSealAndAdmissionAwayFromTheWorkPlaceComposer() {
        noClasses()
                .that(SEAL_OR_ADMISSION)
                .should()
                .dependOnClassesThat(DescribedPredicate.describe(
                        "the work-place composer, its session or the mentor's admission of work feedback",
                        type -> type.isAssignableTo(WorkPlaceCompositions.class)
                                || type.isAssignableTo(OnWorkFeedback.class)
                                || type.getName().equals(WORK_PLACE_COMPOSER)))
                .because("a seal hands the review to its producer and never composes for it")
                .check(classes);
    }

    @Test
    void shouldRefuseADirectStartOrSubmitFromAnotherClass() {
        JavaClasses fixture = new ClassFileImporter().importClasses(DirectSeal.class);
        assertThatThrownBy(() -> submitOnlyThroughTheDecision().check(fixture))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("DirectSeal");
        assertThatThrownBy(() -> startOnlyThroughTheRunner().check(fixture))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("DirectSeal");
    }

    private static ArchRule submitOnlyThroughTheDecision() {
        return noClasses()
                .that(DescribedPredicate.describe("are not the mentor's decision", type -> !named(type, DECISION)))
                .should()
                .callMethodWhere(calls(OnWorkFeedback.class, Set.of("submit")))
                .because("no work copy reaches the send queue without a recorded mentor decision");
    }

    private static ArchRule startOnlyThroughTheRunner() {
        return noClasses()
                .that(DescribedPredicate.describe("are not the mentor's runner", type -> !named(type, RUNNER)))
                .should()
                .callMethodWhere(calls(WorkPlaceCompositions.class, Set.of("prompt", "check")))
                .because("only the mentor's decision starts the work-place composer");
    }

    private static ArchRule composerOnlyThroughItsAdapter() {
        return noClasses()
                .that(DescribedPredicate.describe(
                        "reside outside the composer package",
                        type -> !type.getPackageName().equals(COMPOSER)))
                .should()
                .callMethodWhere(DescribedPredicate.describe(
                        "calls WorkPlaceComposer.[session, check]",
                        (JavaMethodCall call) -> call.getTargetOwner().getName().equals(WORK_PLACE_COMPOSER)
                                && Set.of("session", "check").contains(call.getName())))
                .because("the composer's session starts only behind the mentor's work-place port");
    }

    private static DescribedPredicate<JavaMethodCall> calls(Class<?> owner, Set<String> methods) {
        return DescribedPredicate.describe(
                "calls " + owner.getSimpleName() + "." + methods,
                call -> call.getTargetOwner().isAssignableTo(owner) && methods.contains(call.getName()));
    }

    private static boolean named(JavaClass type, String name) {
        return type.getName().equals(name) || type.getName().startsWith(name + "$");
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class DirectSeal {
        void composeAtSeal(WorkPlaceCompositions places, OnWorkFeedback onWork, SealedReviewRef review) {
            var _ = places.prompt(review);
            var _ = onWork.submit(review.workspaceId(), review.reviewId(), List.of());
        }
    }
}
