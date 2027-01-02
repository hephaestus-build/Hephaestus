package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.PRACTICE_CODE;

import org.junit.jupiter.api.Test;

class PracticesIntegrationBoundaryTest extends HephaestusArchitectureTest {
    @Test
    void shouldKeepWorkspacesIndependentOfPractices() {
        noClasses()
                .that()
                .resideInAPackage(BASE_PACKAGE + ".organizations..")
                .should()
                .dependOnClassesThat()
                .resideInAPackage(BASE_PACKAGE + ".learning..")
                .check(classes);
    }

    @Test
    void shouldReachIntegrationItemsOnlyThroughNeutralPorts() {
        noClasses()
                .that(PRACTICE_CODE)
                .or()
                .resideInAnyPackage(
                        BASE_PACKAGE + ".context.commands..",
                        BASE_PACKAGE + ".notifications..",
                        BASE_PACKAGE + ".platform.jobs..",
                        BASE_PACKAGE + ".operations..",
                        BASE_PACKAGE + ".organizations..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage("..context.entities.items.item..", "..context.entities.events..")
                .check(classes);
    }
}
