package de.tum.cit.aet.hephaestus.learning.practice.mcp;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpScope;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeCatalogController;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeRemoval;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.PreconditionFailedException;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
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
            {"type": "object", "required": ["slug", "etag"], "additionalProperties": false,
             "properties": {"etag": {"type": "string", "description": "The etag from get_practice"}, "slug": {"type": "string", "pattern": "^[a-z0-9][a-z0-9-]{0,63}$"}}}
            """;

    private static final String OUTPUT_SCHEMA = """
            {"type": "object", "required": ["removed"], "additionalProperties": false,
             "properties": {"removed": {"type": "string", "description": "The slug of the removed practice"}}}
            """;

    private final PracticeRemoval removal;
    private final McpSchema.Tool definition;

    RemovePracticeTool(PracticeRemoval removal, JsonMapper jsonMapper) {
        this.removal = removal;
        this.definition = McpTools.writeTool(
                jsonMapper,
                new McpTools.Text(
                        "remove_practice",
                        "Remove a practice",
                        "Deletes a practice in use that has no review history. Pass the slug and etag from get_practice."
                                + " If the practice changed, read it again before you decide whether to delete it."
                                + " A finished trial counts as review history. Use set_practice_state to stop or resume"
                                + " a practice with history. Use remove_practice_draft for a draft."
                                + " To create the practice again, keep the definition from get_practice. Pass it to create_practice,"
                                + " then use try_practice, publish_practice and use_practice_version. For a catalog practice, use adopt_catalog_practice."
                                + " Once the practice is in use, set its feedback mode and group."),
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
            removal.deletePractice(WorkspaceContextHolder.getContext(), slug, McpProjections.deletionTag(arguments));
        } catch (PreconditionFailedException changed) {
            changed.getBody()
                    .setDetail(
                            "The practice changed. Read it again with get_practice before you decide whether to delete it.");
            throw changed;
        } catch (ResponseStatusException refused) {
            if (ProblemType.PRACTICE_HAS_REVIEW_HISTORY
                    .uri()
                    .equals(refused.getBody().getType())) {
                throw ProblemType.PRACTICE_HAS_REVIEW_HISTORY.conflict(
                        "This practice has recorded review history, such as a finished trial, and cannot be"
                                + " deleted. Stop it instead with set_practice_state.",
                        refused);
            }
            throw refused;
        }
        return McpTools.result(new Result(slug));
    }

    record Result(String removed) {}
}
