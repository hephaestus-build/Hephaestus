package de.tum.cit.aet.hephaestus.learning.practice.mcp;

import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeChanges;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeDraftController;
import de.tum.cit.aet.hephaestus.learning.version.PracticePublication;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** {@code publish_practice}: publishes versions. The admin confirms a changed check that no trial answered. */
@Component
@McpToolFor(controller = PracticeDraftController.class, method = "publish", scope = McpScope.PRACTICES_PUBLISH)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class PublishPracticeTool implements McpTool {

    private final PracticeChanges changes;
    private final McpSchema.Tool definition;

    PublishPracticeTool(PracticeChanges changes, JsonMapper jsonMapper) {
        this.changes = changes;
        this.definition = McpTools.writeTool(
                jsonMapper,
                new McpTools.Text(
                        "publish_practice",
                        "Publish practice versions",
                        "Publishes saved practice versions, so that use_practice_version can choose them. Try each"
                                + " version first (try_practice). A version that no trial answered needs confirmNotTested,"
                                + " unless it changes nothing that Hephaestus checks. No review uses a published version until use_practice_version chooses it."
                                + " If what Hephaestus checks changed, name the expectation and the reason that the admin gave."
                                + " A published version cannot be changed or withdrawn: save another version instead."
                                + " For a version that is published already, the call changes nothing and returns what is stored. If one target is refused, none is published."),
                McpPracticeChanges.PUBLISH_INPUT,
                McpPracticeChanges.PUBLISH_OUTPUT,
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
        return McpTools.result(McpPracticeChanges.PublishedVersions.of(
                McpPracticeChanges.withoutContentOfConflicts(() -> changes.publish(
                        WorkspaceContextHolder.getContext(),
                        McpPracticeChanges.answered(arguments),
                        Boolean.TRUE.equals(arguments.get("confirmNotTested")),
                        PracticePublication.Channel.MCP))));
    }
}
