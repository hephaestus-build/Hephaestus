package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.PROVIDER_ADAPTERS;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.PROVIDER_CODE;

import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Only a provider adapter calls its provider. The rest of the server reaches an adapter
 * through the ports of an owner or of a provider family, or through a Spring {@code ApplicationEvent}.
 * The outbox, too, sends through those ports.
 */
class ExternalVendorImportAllowlistTest extends HephaestusArchitectureTest {

    @Test
    @DisplayName("only a provider adapter imports an adapter package or a provider SDK")
    void noExternalVendorImporter() {
        ArchRule rule = noClasses()
                .that(not(resideInAnyPackage(PROVIDER_CODE)))
                .should()
                .dependOnClassesThat(resideInAnyPackage(PROVIDER_ADAPTERS)
                        .or(resideInAnyPackage(
                                "org.kohsuke.github..", "org.gitlab4j..", "com.slack.api..", "com.linecorp.bot..")))
                .because("a provider client is called only by its adapter, so adding or deleting a provider changes"
                        + " only its adapter package");
        rule.check(classes);
    }
}
