package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.INTEGRATION_CODE;

import org.junit.jupiter.api.Test;

/**
 * The copy guardrails run on each tool call of the composer and again at commit, and a refusal must leave every copy
 * as it was (ADR 0121 decision 7). So they reach no persistence, no transaction, no feedback write path and no
 * provider client, not even through another class.
 */
class CopyGuardrailsWriteNothingArchTest extends HephaestusArchitectureTest {
    @Test
    void shouldKeepTheCopyGuardrailsAwayFromEveryWritePath() {
        noClasses()
                .that()
                .resideInAPackage(BASE_PACKAGE + ".mentor.guardrail..")
                .should()
                .transitivelyDependOnClassesThat(resideInAnyPackage(
                                "jakarta.persistence..",
                                "org.springframework.data..",
                                "org.springframework.jdbc..",
                                "org.springframework.transaction..",
                                BASE_PACKAGE + ".mentor.feedback..",
                                BASE_PACKAGE + ".reviews.feedback..",
                                BASE_PACKAGE + ".delivery.action..")
                        .or(resideInAnyPackage(INTEGRATION_CODE)))
                .because("a guardrail returns its refusal and writes no copy state")
                .check(classes);
    }
}
