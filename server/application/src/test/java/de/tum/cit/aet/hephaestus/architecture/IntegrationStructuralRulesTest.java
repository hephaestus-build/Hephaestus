package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.GENERATED_GRAPHQL_PACKAGE;
import static de.tum.cit.aet.hephaestus.architecture.ProviderCouplingArchTest.ADAPTERS;
import static de.tum.cit.aet.hephaestus.architecture.ProviderCouplingArchTest.KERNEL;
import static de.tum.cit.aet.hephaestus.architecture.ProviderCouplingArchTest.SHARED;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Structural fitness functions pinning the integration package layout and vendor-neutral core. */
class IntegrationStructuralRulesTest extends HephaestusArchitectureTest {

    private static final Set<String> VENDOR_LITERALS = Set.of("GitHub", "GitLab", "Slack", "Outline");

    @Test
    void scmDomainDoesNotDependOnVendorAdapters() {
        ArchRule rule = noClasses()
                .that()
                .resideInAPackage("[..integration.scm.domain..|de.tum.cit.aet.hephaestus.reviews.scm.domain..|de.tum.cit.aet.hephaestus.work.scm.domain..]")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage("[..integration.scm.github..|de.tum.cit.aet.hephaestus.connections.scm.github..|de.tum.cit.aet.hephaestus.delivery.scm.github..|de.tum.cit.aet.hephaestus.mentor.scm.github..|de.tum.cit.aet.hephaestus.work.scm.github..]", "[..integration.scm.gitlab..|de.tum.cit.aet.hephaestus.connections.scm.gitlab..|de.tum.cit.aet.hephaestus.delivery.scm.gitlab..|de.tum.cit.aet.hephaestus.mentor.scm.gitlab..|de.tum.cit.aet.hephaestus.work.scm.gitlab..|de.tum.cit.aet.hephaestus.workspaces.scm..]")
                .because("SCM shared kernel must remain vendor-neutral.");
        rule.check(classes);
    }

    @Test
    void spiHasNoVendorLiteralIdentifiers() {
        ArchRule rule = classes()
                .that()
                .resideInAPackage("..integration.core.spi..")
                .should(hasNoVendorLiteralIn("simple class name", JavaClass::getSimpleName))
                .because("Unified SPI must be vendor-neutral by name.");
        rule.check(classes);
    }

    @Test
    void coreConsumerHasNoVendorLiteralIdentifiers() {
        ArchRule classRule = classes()
                .that()
                .resideInAPackage("..connections.consumer..")
                .should(hasNoVendorLiteralIn("simple class name", JavaClass::getSimpleName))
                .because("Consumer wiring must be vendor-neutral.");
        ArchRule fieldRule = fields().that()
                .areDeclaredInClassesThat()
                .resideInAPackage("..connections.consumer..")
                .should(hasNoVendorLiteralIn("field name", JavaField::getName))
                .because("Vendor-literal field names re-pin the consumer to a specific provider.");
        ArchRule methodRule = methods()
                .that()
                .areDeclaredInClassesThat()
                .resideInAPackage("..connections.consumer..")
                .should(hasNoVendorLiteralIn("method name", JavaMethod::getName))
                .because("Vendor-literal method names re-pin the consumer to a specific provider.");
        classRule.check(classes);
        fieldRule.check(classes);
        methodRule.check(classes);
    }

    @Test
    void classNamesSpellGitHubAndGitLabAsTheBrandsDo() {
        // The generated GitLab client keeps the schema's own spelling (GLGitlabSubscription).
        ArchRule rule = noClasses()
                .that()
                .resideOutsideOfPackage(GENERATED_GRAPHQL_PACKAGE)
                .should()
                .haveSimpleNameContaining("Github")
                .orShould()
                .haveSimpleNameContaining("Gitlab")
                .because("the brands are spelled GitHub and GitLab; a second spelling splits every search and "
                        + "rename in two.");
        rule.check(classes);
    }

    @Test
    void integrationTopLevelHasOnlyExpectedSubpackages() throws IOException {
        Path local = Path.of("src/main/java");
        Path application = Path.of(BASE_PACKAGE.replace('.', '/'));
        Path sources =
                Files.isDirectory(local.resolve(application)) ? local : Path.of("server/application/src/main/java");
        Path base = sources.resolve(application);
        var actual = new HashSet<Path>();
        // Integration packages live directly under the application or under their owner.
        try (var roots = Files.find(base, 2, (path, attrs) -> attrs.isDirectory() && path.endsWith("integration"))) {
            for (Path root : roots.toList()) {
                try (var children = Files.list(root)) {
                    children.map(sources::relativize).forEach(actual::add);
                }
            }
        }
        var expected = new HashSet<>(KERNEL);
        expected.addAll(ADAPTERS);
        expected.add(SHARED.resolve("package-info.java"));
        // The owners of a review and of the advice keep the rules for submitted work that has no provider.
        expected.add(application.resolve("mentor/integration/submission"));
        expected.add(application.resolve("reviews/integration/submission"));
        assertThat(actual).isEqualTo(expected);
    }

    private static <T> ArchCondition<T> hasNoVendorLiteralIn(String what, Function<? super T, String> identifier) {
        return new ArchCondition<T>("have no vendor literal (GitHub/GitLab/Slack/Outline) in the " + what) {
            @Override
            public void check(T item, ConditionEvents events) {
                String name = identifier.apply(item);
                String literal = findVendorLiteral(name);
                if (literal != null) {
                    events.add(SimpleConditionEvent.violated(
                            item, what + " '" + name + "' contains vendor literal '" + literal + "'"));
                }
            }
        };
    }

    private static @Nullable String findVendorLiteral(String identifier) {
        String lowered = identifier.toLowerCase(Locale.ROOT);
        for (String literal : VENDOR_LITERALS) {
            if (lowered.contains(literal.toLowerCase(Locale.ROOT))) {
                return literal;
            }
        }
        return null;
    }
}
