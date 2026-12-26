package de.tum.cit.aet.hephaestus.calibration.mcp;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditExempt;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import de.tum.cit.aet.hephaestus.calibration.review.PracticeTrialController;
import de.tum.cit.aet.hephaestus.calibration.review.PracticeTrialService;
import de.tum.cit.aet.hephaestus.calibration.review.dto.StartTrialRequestDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.TrialDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.validation.Validator;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code try_practice}: starts a trial as {@code PracticeTrialController.start} does, then waits up to
 * {@code waitSeconds} for it to end. MCP stays stateless (ADR 0110 decision 1): a trial still running is returned with
 * its id, and {@code get_practice_trial} reads it later.
 */
@Component
@McpToolFor(controller = PracticeTrialController.class, method = "start", scope = McpScope.PRACTICES_WRITE)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class TryPracticeTool implements McpTool {

    static final int MAX_WAIT_SECONDS = 50;
    private static final Duration POLL = Duration.ofSeconds(1);

    private static final String INPUT_SCHEMA = """
            {"type": "object", "required": ["practiceSlug", "requestKey"], "additionalProperties": false,
             "properties": {
               "requestKey": {"type": "string", "format": "uuid"},
               "practiceSlug": {"type": "string", "pattern": "^[a-z0-9][a-z0-9-]{0,63}$"},
               "practiceVersionId": {"type": "string", "pattern": "^[1-9][0-9]*$",
                                     "description": "Use versionId from create_practice or save_practice_draft, or proposedVersionId from update_practice. Defaults to the current version."},
               "itemUrl": {"type": "string", "maxLength": 2048,
                           "description": "The address of a GitHub pull request or issue, or a GitLab merge request or issue. Give it or itemId"},
               "itemId": {"type": "string", "pattern": "^[1-9][0-9]*$",
                          "description": "The item to try it on: a pull request, merge request or issue, or a team's board. Give it or itemUrl"},
               "submittedVersionId": {"type": "string", "format": "uuid",
                                      "description": "For a team's board, the submitted version of the board to try; without it the newest version that can still be read. Not a practice version: that is practiceVersionId"},
               "waitSeconds": {"type": "integer", "minimum": 0, "maximum": %d,
                               "description": "How long to wait for the trial to end before the tool returns it still running. Default 30"}}}
            """.formatted(MAX_WAIT_SECONDS);

    private final PracticeTrialService trials;
    private final McpTrialOutput output;
    private final JsonMapper jsonMapper;
    private final Validator validator;
    private final McpSchema.Tool definition;

    TryPracticeTool(PracticeTrialService trials, McpTrialOutput output, JsonMapper jsonMapper, Validator validator) {
        this.trials = trials;
        this.output = output;
        this.jsonMapper = McpTools.withNulls(jsonMapper);
        this.validator = validator;
        this.definition = McpTools.writeTool(
                jsonMapper,
                new McpTools.Text(
                        "try_practice",
                        "Try a practice on one item",
                        "Runs one version of a practice on one pull request, merge request or issue, or on one"
                                + " submitted version of a team's board, as a review does, and returns the trial. Save the version first with save_practice_draft."
                                + " For a team's board, give itemId. submittedVersionId is optional: without it the trial"
                                + " reads the newest submitted version that can still be read. practiceVersionId still"
                                + " names the practice version to try, such as a draft or a proposal. Without it the"
                                + " trial runs the current version. Retry with the same requestKey to get the same trial. Use a new UUID for a new trial."
                                + " The trial counts against the workspace's AI budget, and a workspace runs only a"
                                + " few trials at once. It needs no undo: it changes no configuration, and its trial output"
                                + " expires. If the trial is still running after waitSeconds, read it later with"
                                + " get_practice_trial." + McpTrial.DESCRIPTION),
                INPUT_SCHEMA,
                McpTrial.SCHEMA,
                McpTools.Effect.ADDS);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    @AuditExempt(reason = "A trial records its requester on its review row and changes no configuration")
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        int waitSeconds = Math.clamp(McpTools.optionalInt(arguments, "waitSeconds", 30), 0, MAX_WAIT_SECONDS);
        var request = new HashMap<>(arguments);
        request.remove("waitSeconds");
        String rawKey = McpTools.requiredString(arguments, "requestKey");
        request.remove("requestKey");
        UUID key;
        try {
            key = UUID.fromString(rawKey);
            if (!key.toString().equalsIgnoreCase(rawKey)) throw new IllegalArgumentException();
        } catch (IllegalArgumentException malformed) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use a UUID for requestKey.", malformed);
        }
        // The handler's field is versionId. The tool names it submittedVersionId, so that a client never confuses it
        // with practiceVersionId. A refusal must name it the same way, so the tool reads it before the handler's type.
        Object submitted = request.remove("submittedVersionId");
        if (submitted != null) request.put("versionId", submittedVersion(submitted));
        var start = McpTools.input(jsonMapper, validator, request, StartTrialRequestDTO.class);
        long workspaceId = WorkspaceContextHolder.getContext().id();
        long account = SecurityUtils.getCurrentAccountId()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        UUID id = trials.start(workspaceId, start, account, key);
        TrialDTO trial = awaitEnd(workspaceId, id, account, Instant.now().plusSeconds(waitSeconds));
        return output.result(trial, account);
    }

    /** Read as the handler reads versionId: UUID.fromString accepts shortened forms that Jackson refuses. */
    private UUID submittedVersion(Object submitted) {
        try {
            return jsonMapper.convertValue(submitted, UUID.class);
        } catch (JacksonException | IllegalArgumentException malformed) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "The argument submittedVersionId does not have the shape that the tool's input schema describes.",
                    malformed);
        }
    }

    private TrialDTO awaitEnd(long workspaceId, UUID id, long account, Instant deadline) {
        var trial = trials.get(workspaceId, id, account);
        while (!trial.status().isTerminal() && Instant.now().isBefore(deadline)) {
            try {
                Thread.sleep(POLL);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            }
            trial = trials.get(workspaceId, id, account);
        }
        return trial;
    }
}
