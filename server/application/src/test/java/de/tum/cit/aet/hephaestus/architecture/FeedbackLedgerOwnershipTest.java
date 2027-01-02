package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import org.junit.jupiter.api.Test;

class FeedbackLedgerOwnershipTest extends HephaestusArchitectureTest {
    @Test
    void shouldKeepFeedbackRepositoriesInsideTheirOwningModule() {
        noClasses()
                .that()
                .resideOutsideOfPackages("..mentoring..")
                .should()
                .dependOnClassesThat(resideInAnyPackage("..mentoring.conversations.feedback.."))
                .because("the runtime writes feedback through the review feedback port")
                .check(classes);
    }
}
