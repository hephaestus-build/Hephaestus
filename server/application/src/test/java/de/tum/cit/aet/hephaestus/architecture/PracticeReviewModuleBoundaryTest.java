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
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalAttemptCredential;
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalRoute;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PublicRepositoryVisibility;
import de.tum.cit.aet.hephaestus.context.evidence.ConversationFeedbackErasure;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("architecture")
class PracticeReviewModuleBoundaryTest {
    /** The runtime, its models and the code that prepares and handles its jobs, without the values that it publishes. */
    private static final DescribedPredicate<JavaClass> AGENT_INTERNALS = resideInAnyPackage(AGENT_CODE)
            .or(resideInAnyPackage(
                    BASE_PACKAGE + ".reviews.[runs|evidence|requests].[context|job]..",
                    BASE_PACKAGE + ".evaluation.cases.."))
            .and(not(resideInAnyPackage(
                    BASE_PACKAGE + ".ai.models.spi..",
                    BASE_PACKAGE + ".ai.usage.spi..",
                    BASE_PACKAGE + ".mentoring.conversations.spi..")));

    @Test
    void shouldKeepDomainAndProviderTypesOutOfCoreProducts() {
        noClasses()
                .that(resideInAPackage(BASE_PACKAGE + "..")
                        .and(not(resideInAnyPackage(PROVIDER_CODE)))
                        .and(not(resideInAPackage(BASE_PACKAGE + ".context.queries.activity.."))))
                .should()
                .dependOnClassesThat(resideInAnyPackage(PROVIDER_CODE))
                .because("domain adapters resolve provider identity and evidence through neutral ports")
                .check(classes);
    }

    @Test
    void shouldKeepSharedReviewPortsFreeOfPersistenceAndOrchestration() {
        noClasses()
                .that()
                .resideInAnyPackage(
                        BASE_PACKAGE + ".[ai|mentoring|learning|reviews].*.spi..",
                        BASE_PACKAGE + ".[context.commands|learning|organizations.workspaces].spi..")
                .or()
                .haveFullyQualifiedName(ConversationFeedbackErasure.class.getName())
                .and()
                .haveSimpleNameNotEndingWith("package-info")
                .and()
                // A check that Workspaces publishes beside its ports.
                .doNotBelongToAnyOf(PublicRepositoryVisibility.class)
                .should()
                .dependOnClassesThat(resideInAnyPackage("jakarta.persistence..", "org.springframework..")
                        // A person's own call carries the route and the credential of its admission.
                        .or(AGENT_INTERNALS
                                .and(not(equivalentTo(PersonalRoute.class)))
                                .and(not(equivalentTo(PersonalAttemptCredential.class)))))
                .check(classes);
    }

    @Test
    void shouldKeepAdmissionAndFeedbackTextIndependentOfAgentJobs() {
        noClasses()
                .that()
                .resideInAnyPackage(
                        BASE_PACKAGE + ".reviews.[runs|evidence].admission..",
                        BASE_PACKAGE + ".context.commands.text..")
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
