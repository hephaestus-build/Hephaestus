package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.PRACTICE_CODE;

import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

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
                    .resideInAnyPackage(
                            "..operations.contributors..", "..context.integrations.github.queries.contributors..")
                    .should()
                    .dependOnClassesThat(PRACTICE_CODE)
                    .because("Contributors module should not depend on practices");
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
                    .resideOutsideOfPackage("de.tum.cit.aet.hephaestus.organizations.workspaces..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAPackage("de.tum.cit.aet.hephaestus.organizations.workspaces.adapter..")
                    .because("Workspace adapters are internal - use workspace public API");
            rule.check(classes);
        }

        /** The adapters of the followed repositories are details of Work. */
        @Test
        void followedRepositoryAdaptersAreInternal() {
            ArchRule rule = noClasses()
                    .that()
                    .resideOutsideOfPackage("de.tum.cit.aet.hephaestus.context.entities.items..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAPackage("de.tum.cit.aet.hephaestus.context.queries.workspace.adapter..")
                    .because("The adapters of Work are internal - use the ports in context.entities.items.spi");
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
                    .resideInAPackage("..organizations.workspaces.validation..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAnyPackage(
                            "..activity..",
                            "..conversation..",
                            "..mentoring.conversations..",
                            "..mentoring.sessions.web..",
                            "..context.entities.items.scm.sync..")
                    .because("Validation should be pure logic without external service dependencies");
            rule.check(classes);
        }
    }
}
