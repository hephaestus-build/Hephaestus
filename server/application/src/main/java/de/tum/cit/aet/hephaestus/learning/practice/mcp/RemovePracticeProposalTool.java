package de.tum.cit.aet.hephaestus.learning.practice.mcp;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpScope;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeDraftController;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeDraftService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code remove_practice_proposal}: takes a proposal for a practice in use out of the list, as {@code
 * PracticeDraftController.dismissProposal} does.
 */
@Component
@McpToolFor(controller = PracticeDraftController.class, method = "dismissProposal", scope = McpScope.PRACTICES_WRITE)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class RemovePracticeProposalTool implements McpTool {

    private static final String INPUT_SCHEMA = """
            {"type": "object", "required": ["versionId"], "additionalProperties": false,
             "properties": {"versionId": {"type": "string", "pattern": "^[1-9][0-9]{0,17}$",
               "description": "The versionId of list_practice_proposals, or the proposedVersionId of update_practice"}}}
            """;

    private static final String OUTPUT_SCHEMA = """
            {"type": "object", "required": ["removed"], "additionalProperties": false,
             "properties": {"removed": {"type": "string", "description": "The versionId of the removed proposal"}}}
            """;

    private final PracticeDraftService drafts;
    private final McpSchema.Tool definition;

    RemovePracticeProposalTool(PracticeDraftService drafts, JsonMapper jsonMapper) {
        this.drafts = drafts;
        this.definition = McpTools.writeTool(
                jsonMapper,
                new McpTools.Text(
                        "remove_practice_proposal",
                        "Remove a practice proposal",
                        "Takes a definition saved beside a practice in use out of list_practice_proposals and out of"
                                + " Practice setup, for every admin. The version and its trials stay, and the practice"
                                + " does not change. The current version and a draft practice's version are refused:"
                                + " remove a draft with remove_practice_draft. Undo it by saving the same definition"
                                + " again with update_practice or save_practice_draft."),
                INPUT_SCHEMA,
                OUTPUT_SCHEMA,
                McpTools.Effect.REMOVES);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_DEFINITION")
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        String versionId = McpTools.requiredString(arguments, "versionId");
        drafts.dismissProposal(WorkspaceContextHolder.getContext(), Long.parseLong(versionId));
        return McpTools.result(new Result(versionId));
    }

    record Result(String removed) {}
}
