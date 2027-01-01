package de.tum.cit.aet.hephaestus.evaluation.runs.mcp;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.clients.spi.McpWriteAccess;
import de.tum.cit.aet.hephaestus.evaluation.runs.PracticeTrialService;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.TrialDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Both a trial that just finished and a stored trial require current access at the point of disclosure. */
@Component
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class McpTrialOutput {

    private final PracticeTrialService trials;
    private final McpWriteAccess access;
    private final JsonMapper jsonMapper;

    McpTrialOutput(PracticeTrialService trials, McpWriteAccess access, JsonMapper jsonMapper) {
        this.trials = trials;
        this.access = access;
        this.jsonMapper = McpTools.withNulls(jsonMapper);
    }

    /**
     * Reads a trial while a tool waits for it. A reader who lost the admin role during the wait reads the trial as
     * unknown, so the role is checked then, and the refusal is the one at entry.
     */
    TrialDTO read(UUID trial, long account) {
        var workspace = WorkspaceContextHolder.getContext();
        try {
            return trials.get(workspace.id(), trial, account);
        } catch (EntityNotFoundException unknown) {
            access.requireCurrentAdmin(workspace.id(), workspace.slug(), account);
            throw unknown;
        }
    }

    McpSchema.CallToolResult result(TrialDTO trial, long account) {
        var workspace = WorkspaceContextHolder.getContext();
        // First, because the read answers a reader who is no admin any more as for an unknown trial.
        access.requireCurrentAdmin(workspace.id(), workspace.slug(), account);
        var read = trials.forClient(workspace.id(), trial, account);
        return McpTools.result(jsonMapper.convertValue(McpTrial.of(read), Map.class));
    }
}
