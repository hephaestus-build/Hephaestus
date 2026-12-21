package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.equivalentTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.AGENT_CODE;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.PROVIDER_CODE;
import static de.tum.cit.aet.hephaestus.architecture.HephaestusArchitectureTest.classes;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalAttemptCredential;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalReadiness;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalRoute;
import de.tum.cit.aet.hephaestus.workspaces.spi.PublicRepositoryVisibility;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("architecture")
class PracticeReviewModuleBoundaryTest {
    /** The runtime, its models and the code that prepares and handles its jobs, without the values that it publishes. */
    private static final DescribedPredicate<JavaClass> AGENT_INTERNALS = resideInAnyPackage(AGENT_CODE)
            .or(resideInAnyPackage(BASE_PACKAGE + ".reviews.[composer|context|handler|job|practice|proxy|runtime].."))
            .and(not(resideInAnyPackage(
                    BASE_PACKAGE + ".agentruns.spi..", BASE_PACKAGE + ".mentor.conversation.spi..")));

    @Test
    void shouldKeepDomainAndProviderTypesOutOfCoreProducts() {
        // The activity page reads the source-control mirror, and a product report becomes an issue of the operator.
        noClasses()
                .that(resideInAPackage(BASE_PACKAGE + "..")
                        .and(not(resideInAnyPackage(PROVIDER_CODE)))
                        .and(not(resideInAnyPackage(
                                BASE_PACKAGE + ".work.activity..", BASE_PACKAGE + ".operations.productfeedback.."))))
                .should()
                .dependOnClassesThat(resideInAnyPackage(PROVIDER_CODE))
                .because("domain adapters resolve provider identity and evidence through neutral ports")
                .check(classes);
    }

    @Test
    void shouldKeepSharedReviewPortsFreeOfPersistenceAndOrchestration() {
        noClasses()
                .that()
                .resideInAPackage(BASE_PACKAGE + ".[agentruns|delivery|mentor|practices|reviews|workspaces].spi..")
                .and()
                .haveSimpleNameNotEndingWith("package-info")
                .and()
                // A check that Workspaces publishes beside its ports.
                .doNotBelongToAnyOf(PublicRepositoryVisibility.class)
                .should()
                .dependOnClassesThat(resideInAnyPackage("jakarta.persistence..", "org.springframework..")
                        // FrozenRoute copies the values published by personal admission, a person's own call
                        // carries the credential that it issued, and a refused question names its readiness.
                        .or(AGENT_INTERNALS
                                .and(not(equivalentTo(PersonalRoute.class)))
                                .and(not(equivalentTo(PersonalAttemptCredential.class)))
                                .and(not(equivalentTo(PersonalReadiness.class)))))
                .check(classes);
    }

    @Test
    void shouldKeepAdmissionAndFeedbackTextIndependentOfAgentJobs() {
        noClasses()
                .that()
                .resideInAnyPackage(
                        BASE_PACKAGE + ".reviews.review.admission..", BASE_PACKAGE + ".mentor.feedback.text..")
                .should()
                .dependOnClassesThat(AGENT_INTERNALS)
                .because(
                        "the runtime supplies evidence and owns the attempt, while practices decides what a result means")
                .check(classes);
    }

    @Test
    void shouldKeepProductProofIndependentOfRetainedJobs() {
        noClasses()
                .that()
                .haveNameMatching(".*\\.(Result|Feedback)")
                .should()
                .dependOnClassesThat(AGENT_INTERNALS)
                .because("results and feedback retain their review after runtime jobs expire")
                .check(classes);
    }
}
