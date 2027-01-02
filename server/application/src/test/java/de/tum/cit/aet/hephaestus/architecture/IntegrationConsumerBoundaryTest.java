package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.AGENT_CODE;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Locks the consumer surface in place.
 *
 * <ol>
 *   <li>{@code context/entities/items/scm/sync/} holds no production code of its own, only its subpackages do.
 *       The unified consumer fleet lives under {@code context/sync/inbox/}, and each sync driver
 *       lives with its provider. New code there would re-grow the coupling this boundary exists to prevent.</li>
 *   <li>The code that runs for the agent role never imports {@code context.sync.inbox..} or {@code context.connections.inbox..}.
 *       Consumer beans are server-role-only ({@link de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole#SERVER_PROPERTY});
 *       letting the agent role link against them would re-introduce the bean-cluster
 *       leak that ADR 0008 separates by role.</li>
 * </ol>
 *
 * <p>Both rules are intentionally allow-list shaped: violations name the offending class so
 * accidental drift from a refactor surfaces as a precise failure, not a vague "package
 * boundary breached".
 */
class IntegrationConsumerBoundaryTest extends HephaestusArchitectureTest {

    @Test
    void scmSyncIsEmptyOfNonBackfillCode() {
        List<String> violations = classes.stream()
                .filter(c -> c.getPackageName().equals("de.tum.cit.aet.hephaestus.context.entities.items.scm.sync"))
                .map(JavaClass::getFullName)
                .collect(Collectors.toList());

        assertThat(violations)
                .as(
                        "context/entities/items/scm/sync/ must be empty of production code: the unified consumer lives under "
                                + "context/sync/inbox/ and the sync drivers live with their provider")
                .isEmpty();
    }

    @Test
    void agentDoesNotDependOnIntegrationConsumer() {
        noClasses()
                .that()
                .resideInAnyPackage(AGENT_CODE)
                .or()
                .resideInAnyPackage(BASE_PACKAGE + ".reviews..", BASE_PACKAGE + ".evaluation..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(
                        BASE_PACKAGE + ".context.sync.inbox..", BASE_PACKAGE + ".context.connections.inbox..")
                .because("the agent run queue is PostgreSQL-backed; depending on "
                        + "the inbox would mix bean clusters across roles and break the "
                        + "runtime-role isolation locked by RuntimeRoleBoundaryTest")
                .check(classes);
    }
}
