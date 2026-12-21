package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.belongToAnyOf;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.PRACTICE_CODE;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.PROVIDER_PORTS;
import static de.tum.cit.aet.hephaestus.architecture.conditions.HephaestusConditions.beFinalOrHaveOnlyPrivateConstructors;
import static de.tum.cit.aet.hephaestus.architecture.conditions.HephaestusConditions.beImmutable;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.lang.ArchRule;
import de.tum.cit.aet.hephaestus.agentruns.spi.ReviewAttemptNumber;
import de.tum.cit.aet.hephaestus.delivery.spi.OnWorkCopyDeadline;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.PublicRepositoryVisibility;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryReadersProvider;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryScopeProvider;
import de.tum.cit.aet.hephaestus.workspaces.spi.RoleHolder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.data.repository.Repository;

/**
 * Module Boundary Tests - Architecture Enforcement.
 *
 * <h2>Architecture: Modular Monolith with Multi-Provider Support</h2>
 * <ul>
 *   <li><b>work.scm</b> - Shared kernel for git provider data sync (GitHub and GitLab)</li>
 *   <li><b>workspace</b> - Cross-cutting context (multi-tenancy)</li>
 *   <li><b>Feature modules</b> - activity, conversation, practices depend on both</li>
 *   <li><b>Provider subpackages</b> - github/ and gitlab/ isolate provider-specific logic</li>
 * </ul>
 *
 * <h2>Key Boundaries Enforced</h2>
 * <ol>
 *   <li><b>work.scm isolation</b> - Cannot depend on feature modules (uses SPI for callbacks)</li>
 *   <li><b>SPI pattern</b> - an owner defines contracts in its spi package; workspaces.adapter implements</li>
 *   <li><b>Provider isolation</b> - GitHub- and GitLab-specific classes must be in github/ and gitlab/ subpackages</li>
 *   <li><b>Domain events</b> - Cross-cutting concerns via events, not direct coupling</li>
 * </ol>
 *
 * @see ArchitectureTestConstants
 */
@DisplayName("Module Boundaries")
class ModuleBoundaryTest extends HephaestusArchitectureTest {

    @Nested
    class SpiPatternTests {

        /**
         * The ports that the owners publish for the providers should be interfaces.
         *
         * <p>SPIs define contracts that external modules implement to provide
         * workspace context, authentication, and sync targets to the core.
         */
        @Test
        void spiClassesAreInterfaces() {
            ArchRule rule = classes()
                    .that()
                    .resideInAnyPackage(PROVIDER_PORTS)
                    .and()
                    .doNotBelongToAnyOf(
                            // Not ports: values and one check that the owners keep beside their ports.
                            OnWorkCopyDeadline.class,
                            PublicRepositoryVisibility.class,
                            ReviewAttemptNumber.class,
                            ReviewWithholdings.class)
                    .and()
                    .areNotRecords()
                    .and()
                    .areNotEnums()
                    .and()
                    .areNotMemberClasses()
                    .and()
                    .areNotAnonymousClasses()
                    .and()
                    .haveSimpleNameNotEndingWith("Exception")
                    .should()
                    .beInterfaces()
                    .because("SPI classes define contracts and should be interfaces (exceptions excepted)");
            rule.check(classes);
        }

        /**
         * Adapters in workspace.adapter should implement SPI interfaces.
         *
         * <p>The workspace module bridges workspace-specific data (tokens, targets)
         * to the source-control sync engine via adapter implementations.
         */
        @Test
        void workspaceAdaptersImplementSpis() {
            ArchRule rule = classes()
                    .that()
                    .resideInAPackage("de.tum.cit.aet.hephaestus.workspaces.adapter..")
                    .and()
                    .areNotInterfaces()
                    .and()
                    .areNotMemberClasses() // Exclude anonymous inner classes
                    .and()
                    .areNotAnonymousClasses() // Exclude anonymous classes
                    .and()
                    .haveSimpleNameNotContaining("$") // Exclude generated inner classes
                    .and()
                    .haveSimpleNameNotEndingWith("Test")
                    .should()
                    .implement(JavaClass.Predicates.resideInAPackage("..spi.."))
                    .because("Workspace adapters bridge workspace context to source control via SPIs");
            rule.check(classes);
        }

        /**
         * SPI interfaces should be framework-agnostic.
         *
         * <p>SPIs define pure contracts without Spring dependencies to ensure
         * the core sync engine remains portable.
         */
        @Test
        @DisplayName("SPIs do not depend on Spring framework")
        void spiInterfacesAreFrameworkAgnostic() {
            ArchRule rule = noClasses()
                    .that()
                    .resideInAPackage("..spi..")
                    .and()
                    .areInterfaces()
                    .should()
                    .dependOnClassesThat()
                    .resideInAnyPackage(
                            "org.springframework.stereotype..",
                            "org.springframework.beans..",
                            "org.springframework.context..")
                    .because("SPIs should be framework-agnostic contracts");
            rule.check(classes);
        }
    }

    @Nested
    @DisplayName("Gitprovider Bounded Context")
    class GitproviderBoundaryTests {

        /**
         * Vendor-neutral SCM domain should not depend on feature modules.
         *
         * <p>The vendor-neutral SCM layer (the scm packages minus the per-vendor
         * adapters scm.github/scm.gitlab) is the core ETL engine for git data sync.
         * It should not have direct dependencies on workspace, activity, or other
         * feature modules - only on the four ports of Workspaces that the rule names.
         *
         * <p>Vendor adapters under scm.github/scm.gitlab are exempt because their job
         * is to bridge workspace-aware concerns into the neutral domain.
         */
        @Test
        void scmDoesNotDependOnWorkspace() {
            ArchRule rule = noClasses()
                    .that()
                    .resideInAPackage("..scm.domain..")
                    .should()
                    .dependOnClassesThat(
                            resideInAnyPackage(BASE_PACKAGE + ".work.workspace..", BASE_PACKAGE + ".workspaces..")
                                    .and(not(resideInAPackage(BASE_PACKAGE + ".workspaces.event")))
                                    .and(not(belongToAnyOf(
                                            AboutRole.class,
                                            RepositoryReadersProvider.class,
                                            RepositoryScopeProvider.class,
                                            RoleHolder.class))))
                    .because("Vendor-neutral SCM domain must depend on SPIs and events, not workspace implementation. "
                            + "Vendor adapters (scm.github/scm.gitlab) are exempt — they bridge workspace concerns.");
            rule.check(classes);
        }

        /**
         * Vendor-neutral SCM domain should not depend on feature modules.
         *
         * <p>This is the SINGLE SOURCE OF TRUTH for vendor-neutral SCM isolation.
         * Cross-cutting concerns should be handled via domain events, not direct dependencies.
         *
         * <p>Vendor adapters (scm.github/scm.gitlab) are exempt for the same reason as
         * {@link #scmDoesNotDependOnWorkspace} — but note this is intentionally lax;
         * vendor adapters shouldn't import feature modules either, but Phase 2 of the
         * unified-integration migration carries forward pre-existing coupling.
         *
         * <p>CRITICAL: Keep this list in sync with the actual feature modules.
         */
        @Test
        void scmDoesNotDependOnFeatureModules() {
            ArchRule rule = noClasses()
                    .that()
                    .resideInAPackage("..scm..")
                    .and()
                    .resideOutsideOfPackages("..scm.github..", "..scm.gitlab..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAnyPackage(
                            "..activity..",
                            "..conversation..",
                            "..delivery.notification..",
                            "[de.tum.cit.aet.hephaestus.accounts|de.tum.cit.aet.hephaestus.accounts.adapter..|de.tum.cit.aet.hephaestus.accounts.spi..]",
                            "..work.contributors..")
                    .because("Vendor-neutral SCM domain must be isolated - use domain events for cross-cutting"
                            + " concerns");
            rule.check(classes);
        }

        /**
         * Provider-specific processors and handlers should be in provider subpackages.
         *
         * <p>To support multiple git providers (GitHub, GitLab), provider-specific
         * logic should be isolated in github/ or gitlab/ subpackages.
         * The sync/ package is allowed to contain orchestrators that dispatch to providers.
         */
        @ParameterizedTest(name = "{0} classes")
        @CsvSource({"GitHub, github", "GitLab, gitlab"})
        void providerSpecificClassesAreInProviderPackages(String provider, String subpackage) {
            ArchRule rule = classes()
                    .that()
                    .haveSimpleNameStartingWith(provider)
                    .and()
                    .resideInAPackage("..scm..")
                    .and()
                    .resideOutsideOfPackage("..sync..") // Sync orchestrators can dispatch to providers
                    .should()
                    .resideInAPackage(".." + subpackage + "..")
                    .because(provider + "-specific logic should be in " + subpackage
                            + "/ subpackages for multi-provider support");
            rule.check(classes);
        }
    }

    @Nested
    class DomainEventPatternTests {

        /**
         * Application domain events should be in events packages.
         *
         * <p>Cross-vendor domain events live in an {@code events} package of their owner; activity
         * events use the activity_event ledger. Generated GraphQL model classes
         * ending in 'Event' are excluded.
         */
        @Test
        void domainEventsAreInEventsPackages() {
            ArchRule rule = classes()
                    .that()
                    .haveSimpleNameEndingWith("Event")
                    .and()
                    .resideInAPackage("..scm..")
                    .and()
                    .resideOutsideOfPackage("..graphql..") // Exclude generated GraphQL model
                    .and()
                    .areNotInterfaces()
                    .and()
                    .areNotMemberClasses() // Exclude nested records in SPI interfaces (e.g., callback DTOs)
                    .should()
                    .resideInAPackage("..events..")
                    .because("Domain events should be in events packages");
            rule.check(classes);
        }
    }

    @Nested
    class UtilityClassPatternTests {

        /**
         * Utility classes should be final or have private constructors.
         *
         * <p>Utility classes contain static methods and should not be instantiated
         * or extended.
         */
        @Test
        void utilityClassesAreFinalOrPrivateConstructor() {
            ArchRule rule = classes()
                    .that()
                    .haveSimpleNameEndingWith("Utils")
                    .or()
                    .haveSimpleNameEndingWith("Util")
                    .or()
                    .haveSimpleNameEndingWith("Helper")
                    .should(beFinalOrHaveOnlyPrivateConstructors())
                    .because("Utility classes should not be instantiated or extended");
            rule.check(classes);
        }
    }

    @Nested
    @DisplayName("DTO Patterns")
    class DtoPatternTests {

        /**
         * DTOs should be records or have only final fields.
         *
         * <p>Immutable DTOs are thread-safe and prevent accidental mutation.
         * Java records are preferred for DTOs.
         */
        @Test
        @DisplayName("DTOs are records or have final fields")
        void dtosAreImmutable() {
            ArchRule rule = classes()
                    .that()
                    .haveSimpleNameEndingWith("DTO")
                    .or()
                    .haveSimpleNameEndingWith("Dto")
                    .should(beImmutable())
                    .because("DTOs should be immutable for thread safety");
            rule.check(classes);
        }
    }

    @Nested
    @DisplayName("Repository Patterns")
    class RepositoryPatternTests {

        /**
         * Spring Data repositories should be interfaces.
         *
         * <p>Spring Data automatically implements repository interfaces.
         * Domain entities named "Repository" are excluded from this check.
         */
        @Test
        void springDataRepositoriesAreInterfaces() {
            ArchRule rule = classes()
                    .that()
                    .haveSimpleNameEndingWith("Repository")
                    .and()
                    .resideInAPackage(BASE_PACKAGE + "..")
                    .and()
                    .resideOutsideOfPackage("..graphql..")
                    .and()
                    .areAssignableTo(Repository.class)
                    .should()
                    .beInterfaces()
                    .because("Spring Data repositories should be interfaces");
            rule.check(classes);
        }
    }

    @Nested
    @DisplayName("Exception Patterns")
    class ExceptionPatternTests {

        /**
         * Custom exceptions should extend RuntimeException.
         *
         * <p>Using unchecked exceptions simplifies error handling and
         * prevents exception declaration pollution in method signatures.
         */
        @Test
        void customExceptionsExtendRuntimeException() {
            ArchRule rule = classes()
                    .that()
                    .haveSimpleNameEndingWith("Exception")
                    .and()
                    .resideInAPackage(BASE_PACKAGE + "..")
                    .should()
                    .beAssignableTo(RuntimeException.class)
                    .because("Custom exceptions should be unchecked for cleaner APIs");
            rule.check(classes);
        }
    }

    @Nested
    class SpiBypassDetectionTests {
        /**
         * Activity reads synced data, never the sync orchestration. Vendor adapters are closed to it by
         * {@link ExternalVendorImportAllowlistTest}.
         */
        @Test
        void activityDoesNotDependOnScmSync() {
            ArchRule rule = noClasses()
                    .that()
                    .resideInAPackage(BASE_PACKAGE + ".work.activity..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAPackage("..work.scm.sync..")
                    .because("The activity ledger records through its SPI; it does not drive or read the sync engine");
            rule.check(classes);
        }

        @Test
        void activityOverviewDoesNotDependOnPractices() {
            ArchRule rule = noClasses()
                    .that()
                    .resideInAPackage("..work.activity.overview..")
                    .should()
                    .dependOnClassesThat(PRACTICE_CODE)
                    .because("Activity counts what people did; it never reads practice feedback or results");
            rule.check(classes);
        }
    }

    @Nested
    class FeatureModuleBoundaryTests {

        /**
         * Conversation module should only depend on work.scm and shared modules.
         *
         * <p>Conversation is a standalone feature that consumes pull request data.
         */
        @Test
        void conversationHasLimitedDependencies() {
            ArchRule rule = noClasses()
                    .that()
                    .resideInAPackage("..conversation..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAnyPackage("..activity..", "..delivery.notification..")
                    .because("Conversation should be isolated from other feature modules");
            rule.check(classes);
        }
    }
}
