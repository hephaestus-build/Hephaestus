package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.belongToAnyOf;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.INTEGRATION_CODE;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.PROVIDER_CODE;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventRecorded;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventService;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventTiming;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventVersionRequested;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventView;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemImports;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemText;
import de.tum.cit.aet.hephaestus.context.entities.items.ProviderStateVersion;
import org.junit.jupiter.api.Test;

/** Mentoring can use the published contracts of lower modules. A provider adapter stays private to its provider. */
class MentorIntegrationDirectionArchitectureTest extends HephaestusArchitectureTest {
    @Test
    void shouldKeepProviderCodeAndInternalIntegrationTypesOutOfMentoring() {
        noClasses()
                .that(MentoringModules.CODE)
                .should()
                .dependOnClassesThat(resideInAnyPackage(PROVIDER_CODE)
                        .or(resideInAnyPackage(
                                BASE_PACKAGE + ".context.sync.inbox..", BASE_PACKAGE + ".context.connections.inbox.."))
                        .or(resideInAnyPackage(INTEGRATION_CODE)
                                .or(belongToAnyOf(
                                        ItemEventRecorded.class,
                                        ItemEventService.class,
                                        ItemEventTiming.class,
                                        ItemEventVersionRequested.class,
                                        ItemEventView.class,
                                        ItemImports.class,
                                        ItemText.class,
                                        ProviderStateVersion.class))
                                .and(not(PublishedTypes.PUBLISHED_VALUES))))
                .because("mentoring reads through published contracts and never calls provider adapters")
                .check(classes);
    }
}
