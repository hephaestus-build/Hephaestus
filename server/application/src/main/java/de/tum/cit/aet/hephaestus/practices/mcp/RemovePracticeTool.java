package de.tum.cit.aet.hephaestus.practices.mcp;

import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.PracticeCatalogController;
import de.tum.cit.aet.hephaestus.practices.PracticeEditedInRepositoryException;
import de.tum.cit.aet.hephaestus.practices.PracticeService;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/** {@code remove_practice}: deletes a practice without review history, as {@code PracticeCatalogController.delete} does. */
@Component
@McpToolFor(controller = PracticeCatalogController.class, method = "delete", scope = McpScope.PRACTICES_WRITE)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class RemovePracticeTool implements McpTool {

    private static final String INPUT_SCHEMA = """
            {"type": "object", "required": ["slug"], "additionalProperties": false,
             "properties": {"slug": {"type": "string", "pattern": "^[a-z0-9][a-z0-9-]{0,63}$"}}}
            """;

    private static final String OUTPUT_SCHEMA = """
            {"type": "object", "required": ["removed"], "additionalProperties": false,
             "properties": {"removed": {"type": "string", "description": "The slug of the removed practice"}}}
            """;

    private final PracticeService practices;
    private final McpSchema.Tool definition;

    RemovePracticeTool(PracticeService practices, JsonMapper jsonMapper) {
        this.practices = practices;
        this.definition = McpTools.writeTool(
                jsonMapper,
                new McpTools.Text(
                        "remove_practice",
                        "Remove a practice",
                        "Deletes a practice in use that has no review history. A finished trial counts as review"
                                + " history, so a practice that you tried and put in use cannot be deleted: stop it instead."
                                + " To stop it, set it to reviewed by nobody with update_practice and its feedback mode to"
                                + " OFF with set_practice_feedback_mode. A stopped practice stays listed. To start it again, set"
                                + " it to reviewed by Hephaestus and choose a feedback mode. remove_practice_draft deletes a"
                                + " draft. Before you remove a practice, keep what"
                                + " get_practice returns: undo it with adopt_catalog_practice, or by trying and activating a draft from create_practice with"
                                + " that definition, then set its feedback mode and group again."),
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
            practices.deletePractice(WorkspaceContextHolder.getContext(), slug);
        } catch (PracticeEditedInRepositoryException refused) {
            throw refused;
        } catch (ResponseStatusException refused) {
            if (refused.getStatusCode().isSameCodeAs(HttpStatus.CONFLICT)) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "This practice has recorded review history, such as a finished trial, and cannot be"
                                + " deleted. Stop it instead: set it to reviewed by nobody with update_practice, and its"
                                + " feedback mode to OFF with set_practice_feedback_mode.",
                        refused);
            }
            throw refused;
        }
        return McpTools.result(new Result(slug));
    }

    record Result(String removed) {}
}
