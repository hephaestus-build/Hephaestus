package de.tum.cit.aet.hephaestus.workflows.runtime;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.lang.ArchRule;
import de.tum.cit.aet.hephaestus.architecture.HephaestusArchitectureTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Architecture boundaries for the unified Pi-runtime kernel.
 *
 * <ul>
 *   <li>{@code workflows.runtime} must not depend on agent-domain packages (practice / conversation) —
 *       the kernel stays role-agnostic.</li>
 * </ul>
 */
class AgentRuntimeBoundaryTest extends HephaestusArchitectureTest {

    private static final String RUNTIME = "de.tum.cit.aet.hephaestus.workflows.runtime..";
    private static final String CONTEXT = "de.tum.cit.aet.hephaestus.workflows.context..";
    private static final String PRACTICE = "de.tum.cit.aet.hephaestus.workflows.practice..";
    private static final String CONVERSATION = "de.tum.cit.aet.hephaestus.workflows.conversation..";
    private static final String TASK = "..workflows.task..";

    @Nested
    class RuntimeBoundary {

        @Test
        @DisplayName("workflows.runtime must not depend on workflows.practice or workflows.conversation")
        void runtimeIndependentOfDomains() {
            ArchRule rule = noClasses()
                    .that()
                    .resideInAPackage(RUNTIME)
                    .should()
                    .dependOnClassesThat()
                    .resideInAnyPackage(PRACTICE, CONVERSATION)
                    .because("workflows.runtime is the shared Pi kernel reused by both domains — it must stay"
                            + " role-agnostic");
            rule.check(classes);
        }
    }

    @Nested
    class TaskBoundary {

        @Test
        @DisplayName("workflows.task must not depend on workflows.practice or workflows.conversation")
        void taskIndependentOfDomains() {
            ArchRule rule = noClasses()
                    .that()
                    .resideInAPackage(TASK)
                    .should()
                    .dependOnClassesThat()
                    .resideInAnyPackage(PRACTICE, CONVERSATION)
                    .because("Task envelope types are wire-format primitives; they must not pull in domain handlers");
            rule.check(classes);
        }
    }

    @Nested
    class PiRunnerProfilePlacement {

        @Test
        @DisplayName("PiRunnerProfile implementations reside in workflows.practice or workflows.conversation")
        void profilesInDomainPackages() {
            ArchRule rule = classes()
                    .that()
                    .implement(PiRunnerProfile.class)
                    .should()
                    .resideInAnyPackage(PRACTICE, CONVERSATION)
                    .because("Each runner kind owns its profile next to its adapter; the kernel sees only the"
                            + " interface");
            rule.check(classes);
        }
    }

    @Nested
    class ContextBoundary {

        @Test
        @DisplayName("workflows.context must not depend on workflows.practice or workflows.conversation")
        void contextCoreIndependentOfDomains() {
            ArchRule rule = noClasses()
                    .that()
                    .resideInAPackage(CONTEXT)
                    .should()
                    .dependOnClassesThat()
                    .resideInAnyPackage(PRACTICE, CONVERSATION)
                    .because("Context orchestration is shared across job types; the providers of domain facts are "
                            + "in the owners of the facts.");
            rule.check(classes);
        }
    }
}
