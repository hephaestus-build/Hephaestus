package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import de.tum.cit.aet.hephaestus.agentruns.conversation.turn.ConversationTurnAdmission;
import de.tum.cit.aet.hephaestus.aimodels.agent.usage.LlmPriceJson;
import de.tum.cit.aet.hephaestus.aimodels.agent.usage.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.mentor.agent.conversation.host.ConversationTurnContexts;
import org.junit.jupiter.api.Test;

/**
 * A run holds its frozen price as an opaque document, and only AI Models reads its rates. The Agent Runs ports, the
 * turn's stored admission and the turn's context build reach the price only through {@code RunModelStarts}, so none of
 * them may name AI Models' price types again.
 */
class RunPriceOpacityArchTest extends HephaestusArchitectureTest {

    @Test
    void shouldKeepTheFrozenPriceOpaqueToRunsAndTurns() {
        noClasses()
                .that()
                .resideInAPackage("de.tum.cit.aet.hephaestus.agentruns.run.model..")
                .or()
                .belongToAnyOf(ConversationTurnAdmission.class, ConversationTurnContexts.class)
                .should()
                .dependOnClassesThat()
                .belongToAnyOf(LlmPriceSnapshot.class, LlmPriceJson.class)
                .because("a run that read AI Models' price types would depend on AI Models again")
                .check(classes);
    }
}
