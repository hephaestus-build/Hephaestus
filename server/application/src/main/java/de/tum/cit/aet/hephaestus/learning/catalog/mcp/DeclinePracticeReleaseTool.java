package de.tum.cit.aet.hephaestus.learning.catalog.mcp;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpScope;
import de.tum.cit.aet.hephaestus.learning.catalog.PracticeReleaseController;
import de.tum.cit.aet.hephaestus.learning.catalog.PracticeReleaseService;
import de.tum.cit.aet.hephaestus.learning.practice.mcp.McpPracticeChanges;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@McpToolFor(controller = PracticeReleaseController.class, method = "decline", scope = McpScope.PRACTICES_PUBLISH)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class DeclinePracticeReleaseTool implements McpTool {
    private static final String INPUT = """
        {"type":"object","required":["slug","expectedVersionId","etag"],"additionalProperties":false,"properties":{
        "slug":{"type":"string"},"expectedVersionId":{"type":"string","pattern":"^[1-9][0-9]{0,17}$"},"etag":{"type":"string"}}}
        """;
    private final PracticeReleaseService releases;
    private final McpSchema.Tool definition;

    DeclinePracticeReleaseTool(PracticeReleaseService releases, JsonMapper json) {
        this.releases = releases;

        this.definition = McpTools.writeTool(
                json,
                new McpTools.Text(
                        "decline_practice_release",
                        "Decline a practice release",
                        "Decline only the release shown by get_practice_release. Keep the current version and package. Reopen with includeDeclined."),
                INPUT,
                """
        {"type":"object","required":["slug"],"additionalProperties":false,"properties":{"slug":{"type":"string"}}}
        """,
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
        var ctx = WorkspaceContextHolder.getContext();
        var slug = McpTools.requiredString(arguments, "slug");
        return McpPracticeChanges.withoutContentOfConflicts(() -> {
            releases.decline(
                    ctx,
                    slug,
                    EntityTagPrecondition.parse(McpTools.requiredString(arguments, "etag")),
                    McpTools.requiredString(arguments, "expectedVersionId"));
            return McpTools.result(Map.of("slug", slug));
        });
    }
}
