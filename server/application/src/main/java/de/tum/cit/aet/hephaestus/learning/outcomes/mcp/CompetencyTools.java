package de.tum.cit.aet.hephaestus.learning.outcomes.mcp;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.signin.grants.McpScope;
import de.tum.cit.aet.hephaestus.learning.entry.mcp.LearningTools;
import de.tum.cit.aet.hephaestus.learning.outcomes.CompetencyService;
import de.tum.cit.aet.hephaestus.learning.outcomes.LearningOutcomeController;
import de.tum.cit.aet.hephaestus.learning.outcomes.dto.UpdateCompetencyLookRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.HashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;

/** The tools that only competencies have: their order and their look. */
final class CompetencyTools {
    private static final String ORDER = """
            {"type": "object", "additionalProperties": false, "required": ["competencies"],
             "properties": {"competencies": {"type": "array", "items": {"type": "string"}}}}
            """;

    private CompetencyTools() {}

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @McpToolFor(controller = LearningOutcomeController.class, method = "order", scope = McpScope.PRACTICES_WRITE)
    @RequiredArgsConstructor
    static class SetOrder implements McpTool {
        private final LearningTools tools;
        private final CompetencyService competencies;

        @Override
        public McpSchema.Tool definition() {
            return tools.change(
                    "set_competency_order",
                    "Set the order of the competencies",
                    "Puts the competencies in a new order. from lists the keys of all competencies as "
                            + "list_learning_entries with type COMPETENCY returned them, from every page and in the "
                            + "same order. to has the same keys in the new order. Undo it with from and to exchanged.",
                    LearningTools.ORDER_INPUT,
                    ORDER,
                    McpTools.Effect.CHANGES);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @AuditExempt(reason = "Order changes presentation only")
        public McpSchema.CallToolResult call(Map<String, Object> arguments) {
            var request = tools.keys(arguments);
            competencies.setOrder(LearningTools.ctx(), request.from(), request.to());
            return McpTools.result(Map.of("competencies", request.to()));
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @McpToolFor(controller = LearningOutcomeController.class, method = "look", scope = McpScope.PRACTICES_WRITE)
    @RequiredArgsConstructor
    static class SetLook implements McpTool {
        private final LearningTools tools;
        private final CompetencyService competencies;

        @Override
        public McpSchema.Tool definition() {
            return tools.change(
                    "set_competency_look",
                    "Set the icon and color of a competency",
                    "Changes the icon and the color of a competency. null takes one away. "
                            + "get_learning_entry returns the ones in use, so undo it with this tool and those "
                            + "values.",
                    LearningTools.LOOK_INPUT,
                    LearningTools.ENTRY,
                    McpTools.Effect.CHANGES);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_ENTRY")
        public McpSchema.CallToolResult call(Map<String, Object> arguments) {
            var look = new HashMap<String, Object>();
            look.put("icon", arguments.get("icon"));
            look.put("color", arguments.get("color"));
            var request = tools.input(look, UpdateCompetencyLookRequestDTO.class);
            return tools.changed(
                    arguments, key -> competencies.setLook(LearningTools.ctx(), key, request.icon(), request.color()));
        }
    }
}
