package de.tum.cit.aet.hephaestus.learning.practice.mcp;

import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeChanges;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeWorkflowController;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** {@code use_practice_version}: makes published versions the ones that new reviews use, or goes back to earlier ones. */
@Component
@McpToolFor(controller = PracticeWorkflowController.class, method = "use", scope = McpScope.PRACTICES_PUBLISH)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class UsePracticeVersionTool implements McpTool {

    private final PracticeChanges changes;
    private final McpSchema.Tool definition;

    UsePracticeVersionTool(PracticeChanges changes, JsonMapper jsonMapper) {
        this.changes = changes;
        this.definition = McpTools.writeTool(
                jsonMapper,
                new McpTools.Text(
                        "use_practice_version",
                        "Use practice versions",
                        "Makes a published version of each named practice the one that new reviews use, with its workflow. Use it"
                                + " also to go back to a version that the practice used before. A draft practice comes into use this way,"
                                + " in feedback mode Off: nobody receives feedback from it until you choose a mode with"
                                + " set_practice_feedback_mode. Reviews still run it, and each run counts against the workspace's AI budget."
                                + " A practice in use cannot become a draft again: set_practice_state stops it. A practice for a team board"
                                + " reviews a team's boards only when that team's review setup offers it. Undo it with the same tool: pass the"
                                + " expectedVersionId that you named as versionId. The first use has no undo. Repeating the call changes nothing. If one"
                                + " target is refused, no practice changes."),
                McpPracticeChanges.USE_INPUT,
                McpPracticeChanges.USE_OUTPUT,
                McpTools.Effect.CHANGES);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_DEFINITION")
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        return McpTools.result(McpPracticeChanges.PracticesInUse.of(McpPracticeChanges.withoutContentOfConflicts(
                () -> changes.use(WorkspaceContextHolder.getContext(), McpPracticeChanges.chosen(arguments)))));
    }
}
