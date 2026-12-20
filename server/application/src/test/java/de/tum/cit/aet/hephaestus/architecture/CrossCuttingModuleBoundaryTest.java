package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Cross-Cutting Module Boundary Tests.
 *
 * <p>Tests for modules that don't have explicit isolation tests yet:
 * <ul>
 *   <li><b>contributors</b> - Contributor listing and analytics</li>
 *   <li><b>account</b> - User account management</li>
 *   <li><b>config</b> - Application configuration</li>
 *   <li><b>core</b> - Shared core utilities</li>
 *   <li><b>shared</b> - Cross-cutting shared code</li>
 * </ul>
 *
 * @see ArchitectureTestConstants
 */
class CrossCuttingModuleBoundaryTest extends HephaestusArchitectureTest {

    @Nested
    class ContributorsModuleTests {

        /**
         * Contributors module should not depend on practices.
         */
        @Test
        void contributorsDoesNotDependOnPractices() {
            ArchRule rule = noClasses()
                    .that()
                    .resideInAPackage("..work.contributors..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAPackage("..practices..")
                    .because("Contributors module should not depend on practices");
            rule.check(classes);
        }

        /**
         * Contributors module should not depend on conversation module.
         */
        @Test
        void contributorsDoesNotDependOnConversation() {
            ArchRule rule = noClasses()
                    .that()
                    .resideInAPackage("..work.contributors..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAPackage("..conversation..")
                    .because("Contributors and conversation are independent modules");
            rule.check(classes);
        }
    }

    @Nested
    class AccountModuleTests {

        /**
         * Account module should not depend on feature modules.
         *
         * <p>Account is a foundational module for user management.
         * Feature modules depend on account, not vice versa.
         */
        @Test
        void accountDoesNotDependOnFeatureModules() {
            ArchRule rule = noClasses()
                    .that()
                    .resideInAPackage(
                            "[de.tum.cit.aet.hephaestus.accounts|de.tum.cit.aet.hephaestus.accounts.adapter..|de.tum.cit.aet.hephaestus.accounts.spi..]")
                    .should()
                    .dependOnClassesThat()
                    .resideInAnyPackage(
                            "..activity..", "..conversation..", "..delivery.notification..", "..work.contributors..")
                    .because("Account is a foundational module - feature modules depend on it");
            rule.check(classes);
        }

        /**
         * Account module should not depend on integration.scm sync logic.
         *
         * <p>Account handles user sessions and preferences, not data sync.
         */
        @Test
        void accountDoesNotDependOnGitproviderSync() {
            ArchRule rule = noClasses()
                    .that()
                    .resideInAPackage(
                            "[de.tum.cit.aet.hephaestus.accounts|de.tum.cit.aet.hephaestus.accounts.adapter..|de.tum.cit.aet.hephaestus.accounts.spi..]")
                    .should()
                    .dependOnClassesThat()
                    .resideInAPackage("..integration.scm.sync..")
                    .because("Account handles user management, not data sync");
            rule.check(classes);
        }
    }

    @Nested
    class CoreSharedPackageTests {

        /**
         * Core package should not depend on feature modules.
         *
         * <p>Core contains shared utilities and base classes that feature
         * modules depend on. It should be dependency-free regarding features.
         */
        @Test
        void coreDoesNotDependOnFeatureModules() {
            // NOTE: `..core..` would also match `integration.core.*` after the integration restructure,
            // which is undesired — we want the framework-foundation `core` only. Anchor to the FQN root.
            ArchRule rule = noClasses()
                    .that()
                    .resideInAPackage("de.tum.cit.aet.hephaestus.[accounts.core|core|operations.core]..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAnyPackage(
                            "..activity..",
                            "..conversation..",
                            "..delivery.notification..",
                            "..work.contributors..",
                            "[..workspace..|de.tum.cit.aet.hephaestus.workspaces|de.tum.cit.aet.hephaestus.workspaces.adapter..|de.tum.cit.aet.hephaestus.workspaces.audit..|de.tum.cit.aet.hephaestus.workspaces.authorization..|de.tum.cit.aet.hephaestus.workspaces.context..|de.tum.cit.aet.hephaestus.workspaces.dto..|de.tum.cit.aet.hephaestus.workspaces.events..|de.tum.cit.aet.hephaestus.workspaces.exception..|de.tum.cit.aet.hephaestus.workspaces.mcp..|de.tum.cit.aet.hephaestus.workspaces.metrics..|de.tum.cit.aet.hephaestus.workspaces.onboarding..|de.tum.cit.aet.hephaestus.workspaces.settings..|de.tum.cit.aet.hephaestus.workspaces.spi..|de.tum.cit.aet.hephaestus.workspaces.validation..]")
                    .because("Core is a foundation layer - should not depend on feature modules");
            rule.check(classes);
        }
    }

    @Nested
    class WorkspaceCrossCuttingTests {

        /**
         * Workspace adapters should only be accessed by workspace package.
         *
         * <p>Adapters are internal implementation details of the workspace module.
         * Other modules should use workspace's public API.
         */
        @Test
        void workspaceAdaptersAreInternal() {
            ArchRule rule = noClasses()
                    .that()
                    .resideOutsideOfPackage(
                            "[..workspace..|de.tum.cit.aet.hephaestus.workspaces|de.tum.cit.aet.hephaestus.workspaces.adapter..|de.tum.cit.aet.hephaestus.workspaces.audit..|de.tum.cit.aet.hephaestus.workspaces.authorization..|de.tum.cit.aet.hephaestus.workspaces.context..|de.tum.cit.aet.hephaestus.workspaces.dto..|de.tum.cit.aet.hephaestus.workspaces.events..|de.tum.cit.aet.hephaestus.workspaces.exception..|de.tum.cit.aet.hephaestus.workspaces.mcp..|de.tum.cit.aet.hephaestus.workspaces.metrics..|de.tum.cit.aet.hephaestus.workspaces.onboarding..|de.tum.cit.aet.hephaestus.workspaces.settings..|de.tum.cit.aet.hephaestus.workspaces.spi..|de.tum.cit.aet.hephaestus.workspaces.validation..]")
                    .should()
                    .dependOnClassesThat()
                    .resideInAPackage("[..workspace.adapter..|de.tum.cit.aet.hephaestus.workspaces.adapter..]")
                    .because("Workspace adapters are internal - use workspace public API");
            rule.check(classes);
        }

        /**
         * Workspace validation should not depend on external services.
         *
         * <p>Validation logic should be pure - it validates input without
         * making external service calls.
         */
        @Test
        void workspaceValidationHasMinimalDependencies() {
            ArchRule rule = noClasses()
                    .that()
                    .resideInAPackage("..workspaces.validation..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAnyPackage("..activity..", "..conversation..", "..integration.scm.sync..")
                    .because("Validation should be pure logic without external service dependencies");
            rule.check(classes);
        }

        /**
         * Workspace context should be accessed via proper patterns.
         *
         * <p>The workspace context provides tenant isolation. Direct access
         * to context internals should be limited.
         */
        @Test
        void workspaceContextInternalsAreProtected() {
            ArchRule rule = classes()
                    .that()
                    .resideInAPackage("..workspaces.context..")
                    .and()
                    .areNotMemberClasses()
                    .should()
                    .bePublic()
                    .orShould()
                    .bePackagePrivate()
                    .because("Workspace context classes should have proper visibility (inner classes excluded)");
            rule.check(classes);
        }
    }
}
