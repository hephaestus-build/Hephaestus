package de.tum.cit.aet.hephaestus.learning.practice.mcp;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpScope;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeDraftController;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeRemoval;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.PreconditionFailedException;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** {@code remove_practice_draft}: deletes a draft practice and its trials, as {@code PracticeDraftController.delete} does. */
@Component
@McpToolFor(controller = PracticeDraftController.class, method = "delete", scope = McpScope.PRACTICES_WRITE)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class RemovePracticeDraftTool implements McpTool {

    private static final String INPUT_SCHEMA = """
            {"type": "object", "required": ["slug", "etag"], "additionalProperties": false,
             "properties": {"etag": {"type": "string", "description": "The etag from list_practice_proposals"}, "slug": {"type": "string", "pattern": "^[a-z0-9][a-z0-9-]{0,63}$"}}}
            """;

    private static final String OUTPUT_SCHEMA = """
            {"type": "object", "required": ["removed"], "additionalProperties": false,
             "properties": {"removed": {"type": "string", "description": "The slug of the removed draft practice"}}}
            """;

    private final PracticeRemoval removal;
    private final McpSchema.Tool definition;

    RemovePracticeDraftTool(PracticeRemoval removal, JsonMapper jsonMapper) {
        this.removal = removal;
        this.definition = McpTools.writeTool(
                jsonMapper,
                new McpTools.Text(
                        "remove_practice_draft",
                        "Remove a draft practice",
                        "Deletes a draft practice and its trials. Pass the slug and etag from list_practice_proposals."
                                + " If the draft changed, read it again before you decide whether to delete it."
                                + " Use remove_practice for a practice in use. You can create a draft again with"
                                + " save_practice_draft and the same files. This does not restore its trials."),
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
        String slug = McpTools.requiredString(arguments, "slug");
        try {
            removal.deleteDraft(WorkspaceContextHolder.getContext(), slug, McpProjections.deletionTag(arguments));
        } catch (PreconditionFailedException changed) {
            changed.getBody()
                    .setDetail(
                            "The practice changed. Read it again with list_practice_proposals before you decide whether to delete it.");
            throw changed;
        }
        return McpTools.result(new Result(slug));
    }

    record Result(String removed) {}
}
