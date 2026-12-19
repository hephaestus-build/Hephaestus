package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Only a provider adapter calls its provider. The rest of the server, and the integration kernel, reach an adapter
 * through the ports of {@code integration.core.spi} or a family SPI, or through a Spring {@code ApplicationEvent}.
 * The outbox, too, sends through those ports.
 */
class ExternalVendorImportAllowlistTest extends HephaestusArchitectureTest {

    private static final String INTEGRATION = "de.tum.cit.aet.hephaestus.integration";

    @Test
    @DisplayName("only a provider adapter imports an adapter package or a provider SDK")
    void noExternalVendorImporter() {
        ArchRule rule = noClasses()
                .that(not(resideInAPackage(
                                "[de.tum.cit.aet.hephaestus.integration|de.tum.cit.aet.hephaestus.mentor.integration.submission|de.tum.cit.aet.hephaestus.reviews.integration.submission|de.tum.cit.aet.hephaestus.work.integration.chat|de.tum.cit.aet.hephaestus.work.integration.docs|de.tum.cit.aet.hephaestus.work.integration.submission].."))
                        .or(resideInAnyPackage(INTEGRATION, INTEGRATION + ".core..", INTEGRATION + ".identity..")))
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(
                        INTEGRATION + ".scm.github..",
                        INTEGRATION + ".scm.gitlab..",
                        INTEGRATION + ".slack..",
                        INTEGRATION + ".outline..",
                        INTEGRATION + ".figma..",
                        INTEGRATION + ".apollon..",
                        "org.kohsuke.github..",
                        "org.gitlab4j..",
                        "com.slack.api..",
                        "com.linecorp.bot..")
                .because("a provider client is called only by its adapter, so adding or deleting a provider changes"
                        + " only its adapter package");
        rule.check(classes);
    }
}
