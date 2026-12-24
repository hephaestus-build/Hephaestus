package de.tum.cit.aet.hephaestus.workspaces.mcp;

import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspaces.review.setup.TeamReviewSetupController;
import de.tum.cit.aet.hephaestus.workspaces.review.setup.TeamReviewSetupService;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/** {@code remove_team_review_setup}: withdraws a team project's review setup, as {@code TeamReviewSetupController.withdraw} does. */
@Component
@McpToolFor(controller = TeamReviewSetupController.class, method = "withdraw", scope = McpScope.PRACTICES_WRITE)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class RemoveTeamReviewSetupTool implements McpTool {

    static final String NO_TEAM = "This workspace has no team project with this teamId, or the team mentor is off."
            + " list_team_projects lists the team projects, or says why there are none.";

    private static final String INPUT_SCHEMA = """
            {"type": "object", "required": ["teamId"], "additionalProperties": false,
             "properties": {"teamId": {"type": "string", "format": "uuid", "description": "The teamId from list_team_projects"}}}
            """;

    private static final String OUTPUT_SCHEMA = """
            {"type": "object", "required": ["removed"], "additionalProperties": false,
             "properties": {"removed": {"type": "string", "format": "uuid",
               "description": "The teamId of the team project, which has no review setup now"}}}
            """;

    private final TeamReviewSetupService teamSetups;
    private final McpSchema.Tool definition;

    RemoveTeamReviewSetupTool(TeamReviewSetupService teamSetups, JsonMapper jsonMapper) {
        this.teamSetups = teamSetups;
        this.definition = McpTools.writeTool(
                jsonMapper,
                new McpTools.Text(
                        "remove_team_review_setup",
                        "Remove a team's review setup",
                        "Removes a team project's review setup. The team has no review setup until"
                                + " set_team_review_setup sets one again. A review that already started keeps its"
                                + " setup. Before you remove it, keep the practiceSlugs of its reviewSetup from"
                                + " list_team_projects, to set the same practices again. A team without a setup stays"
                                + " without one."),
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
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "TEAM_PROJECT")
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        UUID teamId = SetTeamReviewSetupTool.teamId(arguments);
        try {
            teamSetups.withdraw(WorkspaceContextHolder.getContext().id(), teamId);
        } catch (EntityNotFoundException missing) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, NO_TEAM, missing);
        } catch (ConcurrencyFailureException busy) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Another change got in the way. Try again.", busy);
        }
        return McpTools.result(new Result(teamId.toString()));
    }

    record Result(String removed) {}
}
