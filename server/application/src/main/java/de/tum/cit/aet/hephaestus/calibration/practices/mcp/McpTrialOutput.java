package de.tum.cit.aet.hephaestus.calibration.practices.mcp;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.McpWriteAccess;
import de.tum.cit.aet.hephaestus.calibration.practices.review.PracticeTrialService;
import de.tum.cit.aet.hephaestus.calibration.practices.review.dto.TrialDTO;
import de.tum.cit.aet.hephaestus.core.mcp.McpTools;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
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

    McpSchema.CallToolResult result(TrialDTO trial, long account) {
        var workspace = WorkspaceContextHolder.getContext();
        var read = trials.forClient(workspace.id(), trial, account);
        access.requireCurrentAdmin(workspace.id(), workspace.slug(), account);
        return McpTools.result(jsonMapper.convertValue(McpTrial.of(read), Map.class));
    }
}
