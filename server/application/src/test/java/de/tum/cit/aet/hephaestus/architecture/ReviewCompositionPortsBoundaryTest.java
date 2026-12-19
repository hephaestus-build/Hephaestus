package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.describe;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.HephaestusArchitectureTest.classes;

import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.mentor.agent.job.ReviewCompositionContinuation;
import de.tum.cit.aet.hephaestus.mentor.agent.job.WorkPlaceHandoffRepository;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackRepair;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJobRetentionService;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJobTerminal;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewStartService;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("architecture")
class ReviewCompositionPortsBoundaryTest {
    // Class literals, not names: the rule follows the classes when their packages move.
    private static final Set<String> REVIEW_RUNS = Set.of(
            ReviewRunKind.class.getName(),
            ReviewStartService.class.getName(),
            ReviewJobTerminal.class.getName(),
            ReviewJobRetentionService.class.getName());
    private static final Set<String> MENTOR_COMPOSITION = Set.of(
            FeedbackRepair.class.getName(),
            ReviewCompositionContinuation.class.getName(),
            WorkPlaceHandoffRepository.class.getName());

    @Test
    void shouldReachTheMentorsCompositionStateOnlyThroughReviewPorts() {
        noClasses()
                .that(describe(
                        "run, start, end or retain a review", (JavaClass type) -> REVIEW_RUNS.contains(type.getName())))
                .should()
                .dependOnClassesThat(describe(
                        "hold the mentor's composition state",
                        (JavaClass type) -> MENTOR_COMPOSITION.contains(type.getName())))
                .because("the review module owns ReviewFeedbackRepairs, KeptCompositionInputs and HandoffExpiry,"
                        + " and the mentor module implements them")
                .check(classes);
    }
}
