package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.belongToAnyOf;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.PRACTICE_CODE;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.lang.ArchRule;
import de.tum.cit.aet.hephaestus.context.sync.scm.SourceWrites;
import de.tum.cit.aet.hephaestus.context.sync.scm.WorkspaceSyncStarter;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.RoleHolder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("Module Boundaries")
class ModuleBoundaryTest extends HephaestusArchitectureTest {

    @Nested
    class SpiPatternTests {

        /**
         * Adapters in organizations.workspaces.adapter, context.actions.adapter and context.queries.workspace.adapter should implement SPI interfaces.
         *
         * <p>The workspace module bridges workspace-specific data (tokens, targets)
         * to the source-control sync engine via adapter implementations.
         */
        @Test
        void workspaceAdaptersImplementSpis() {
            ArchRule rule = classes()
                    .that()
                    .resideInAnyPackage(
                            "de.tum.cit.aet.hephaestus.context.actions.adapter..",
                            "de.tum.cit.aet.hephaestus.context.queries.workspace.adapter..",
                            "de.tum.cit.aet.hephaestus.organizations.workspaces.adapter..")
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
                    .implement(
                            JavaClass.Predicates.resideInAnyPackage("..spi..", "..organizations.workspaces.contract.."))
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
                    .that(PublishedTypes.PORT_INTERFACES)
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
         * <p>The vendor-neutral SCM layer (the scm packages, without the per-vendor
         * adapters in integrations.github/integrations.gitlab) is the core ETL engine for git data sync.
         * It should not have direct dependencies on workspace, activity, or other
         * feature modules - only on the two ports of Workspaces that the rule names.
         *
         * <p>Vendor adapters in integrations.github/integrations.gitlab are exempt because their job
         * is to bridge workspace-aware concerns into the neutral domain.
         */
        @Test
        void scmDoesNotDependOnWorkspace() {
            ArchRule rule = noClasses()
                    .that()
                    .resideInAnyPackage("..scm.domain..", "..context.queries.scm..", "..context.sync.scm..")
                    // Their work is the state of the workspace: one locks it for a write, one starts its sync.
                    .and()
                    .doNotBelongToAnyOf(SourceWrites.class, WorkspaceSyncStarter.class)
                    .should()
                    .dependOnClassesThat(resideInAnyPackage(
                                    BASE_PACKAGE + ".context.queries.workspace..",
                                    BASE_PACKAGE + ".context.sync.workspace..",
                                    BASE_PACKAGE + ".organizations..")
                            .and(not(resideInAPackage(BASE_PACKAGE + ".organizations.workspaces.event")))
                            .and(not(belongToAnyOf(AboutRole.class, RoleHolder.class))))
                    .because(
                            "Vendor-neutral SCM domain must depend on SPIs and events, not workspace implementation. "
                                    + "Vendor adapters (integrations.github/integrations.gitlab) are exempt — they bridge workspace concerns.");
            rule.check(classes);
        }

        /**
         * Vendor-neutral SCM domain should not depend on feature modules.
         *
         * <p>This is the SINGLE SOURCE OF TRUTH for vendor-neutral SCM isolation.
         * Cross-cutting concerns should be handled via domain events, not direct dependencies.
         *
         * <p>Vendor adapters (integrations.github/integrations.gitlab) are exempt for the same reason as
         * {@link #scmDoesNotDependOnWorkspace} — but note this is intentionally lax;
         * vendor adapters shouldn't import feature modules either, but Phase 2 of the
         * unified-integration migration carries forward pre-existing coupling. The one package that answers
         * workspace requests for GitLab, integrations.gitlab.monitoring, is not exempt.
         *
         * <p>CRITICAL: Keep this list in sync with the actual feature modules.
         */
        @Test
        void scmDoesNotDependOnFeatureModules() {
            ArchRule rule = noClasses()
                    .that()
                    .resideInAnyPackage(
                            "..scm..",
                            "..context.integrations.git..",
                            "..context.integrations.gitlab.entities.items.monitoring..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAnyPackage(
                            "..activity..",
                            "..conversation..",
                            "..mentoring.conversations..",
                            "..mentoring.sessions.web..",
                            "..notifications..",
                            "..platform.jobs..",
                            "de.tum.cit.aet.hephaestus.accounts",
                            "..profile..",
                            "..operations.contributors..",
                            "..context.integrations.github.queries.contributors..")
                    .because("Vendor-neutral SCM domain must be isolated - use domain events for cross-cutting"
                            + " concerns");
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
                    .resideInAPackage(BASE_PACKAGE + ".context.queries.activity..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAPackage("..context.entities.items.scm.sync..")
                    .because(
                            "Activity counts what the tables of a tool hold; it does not drive or read the sync engine");
            rule.check(classes);
        }

        @Test
        void activityOverviewDoesNotDependOnPractices() {
            ArchRule rule = noClasses()
                    .that()
                    .resideInAPackage("..context.queries.activity.overview..")
                    .should()
                    .dependOnClassesThat(PRACTICE_CODE)
                    .because("Activity counts what people did; it never reads practice feedback or results");
            rule.check(classes);
        }
    }
}
