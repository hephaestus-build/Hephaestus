package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.INTEGRATION_CODE;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.PROVIDER_CODE;

import org.junit.jupiter.api.Test;

/** Mentoring can use the published contracts of lower modules. A provider adapter stays private to its provider. */
class MentorIntegrationDirectionArchitectureTest extends HephaestusArchitectureTest {
    @Test
    void shouldKeepProviderCodeAndInternalIntegrationTypesOutOfMentoring() {
        noClasses()
                .that(MentoringModules.CODE)
                .should()
                .dependOnClassesThat(resideInAnyPackage(PROVIDER_CODE)
                        .or(resideInAnyPackage(BASE_PACKAGE + ".context.sync.inbox.."))
                        .or(resideInAnyPackage(INTEGRATION_CODE).and(not(PublishedTypes.PUBLISHED_VALUES))))
                .because("mentoring reads through published contracts and never calls provider adapters")
                .check(classes);
    }
}
