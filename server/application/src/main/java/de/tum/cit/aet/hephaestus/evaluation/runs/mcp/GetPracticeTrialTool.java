package de.tum.cit.aet.hephaestus.evaluation.runs.mcp;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpScope;
import de.tum.cit.aet.hephaestus.evaluation.runs.PracticeTrialController;
import de.tum.cit.aet.hephaestus.evaluation.runs.PracticeTrialService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code get_practice_trial}: reads a trial as {@code PracticeTrialController.get} does, as trial output. It reads, but
 * trial output needs {@code practices:write} (ADR 0110, update of 2026-11-16).
 */
@Component
@McpToolFor(controller = PracticeTrialController.class, method = "get", scope = McpScope.PRACTICES_WRITE)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class GetPracticeTrialTool implements McpTool {

    private static final String INPUT_SCHEMA = """
            {"type": "object", "required": ["trialId"], "additionalProperties": false,
             "properties": {"trialId": {"type": "string", "format": "uuid", "description": "The id that try_practice returned"}}}
            """;

    private final PracticeTrialService trials;
    private final McpTrialOutput output;
    private final McpSchema.Tool definition;

    GetPracticeTrialTool(PracticeTrialService trials, McpTrialOutput output, JsonMapper jsonMapper) {
        this.trials = trials;
        this.output = output;
        this.definition = McpTools.readTool(
                jsonMapper,
                "get_practice_trial",
                "Read a trial",
                "Reads a trial you started: its status and, once it ended, what the practice found."
                        + " Call get_practice_trial again while the status is not final."
                        + " If you lost the trial ID, repeat try_practice with the same requestKey and inputs."
                        + McpTrial.DESCRIPTION,
                INPUT_SCHEMA,
                McpTrial.SCHEMA);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        UUID id;
        try {
            id = UUID.fromString(McpTools.requiredString(arguments, "trialId"));
        } catch (IllegalArgumentException unreadable) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "The argument trialId is not a trial id.", unreadable);
        }
        long workspaceId = WorkspaceContextHolder.getContext().id();
        long account = SecurityUtils.getCurrentAccountId()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        var trial = trials.get(workspaceId, id, account);
        return output.result(trial, account);
    }
}
