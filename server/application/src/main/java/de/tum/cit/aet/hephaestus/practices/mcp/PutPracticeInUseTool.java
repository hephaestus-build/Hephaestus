package de.tum.cit.aet.hephaestus.practices.mcp;

import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.PracticeDraftController;
import de.tum.cit.aet.hephaestus.practices.PracticeDraftService;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code put_practice_in_use}: puts a draft practice in use, as {@code PracticeDraftController.activate} does. The
 * handler's body names the state "ACTIVE", because a practice in use cannot become a draft again, so the tool takes no
 * state. The app shows a missing trial before the step; a client has no page, so the answer says it.
 */
@Component
@McpToolFor(controller = PracticeDraftController.class, method = "activate", scope = McpScope.PRACTICES_WRITE)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class PutPracticeInUseTool implements McpTool {

    private static final String INPUT_SCHEMA = """
            {"type": "object", "required": ["slug"], "additionalProperties": false,
             "properties": {
               "slug": {"type": "string", "pattern": "^[a-z0-9][a-z0-9-]{0,63}$"},
               "expectedVersionId": {"type": "string", "pattern": "^[1-9][0-9]*$",
                 "description": "The versionId that list_practice_drafts returned. If the draft changed since, it stays a draft"}}}
            """;

    private static final String OUTPUT_SCHEMA = """
            {"type": "object", "required": ["slug", "state", "feedbackMode", "tried", "warning"], "additionalProperties": false,
             "properties": {"slug": {"type": "string"}, "state": {"type": "string"},
                            "feedbackMode": {"type": "string", "description": "The practice's own feedback mode"},
                            "tried": {"type": "boolean", "description": "true when a trial of this version finished, whoever ran it"},
                            "warning": {"type": ["string", "null"], "description": "Tell it to the admin. Null when a trial finished"}}}
            """;

    private static final String UNTRIED = "No finished trial for this version. Its feedback mode is Off. If"
            + " try_practice accepts this kind of work, run it and read what it finds before you choose another"
            + " mode.";

    private final PracticeDraftService drafts;
    private final McpSchema.Tool definition;

    PutPracticeInUseTool(PracticeDraftService drafts, JsonMapper jsonMapper) {
        this.drafts = drafts;
        this.definition = McpTools.writeTool(
                jsonMapper,
                new McpTools.Text(
                        "put_practice_in_use",
                        "Put a draft practice in use",
                        "Puts a draft practice in use, so that reviews can select it. If try_practice"
                                + " accepts this kind of work, run it on the current version first: without a finished trial the practice still goes in"
                                + " use, and the answer has a warning. The practice starts in feedback mode Off: nobody receives"
                                + " feedback from it until you choose a mode with set_practice_feedback_mode. Reviews"
                                + " still run it, and each run counts against the workspace's AI budget. A practice in"
                                + " use cannot become a draft again. To stop it, set_practice_feedback_mode OFF stops"
                                + " its feedback, and update_practice to reviewed by nobody stops its reviews and"
                                + " their AI use; it stays in use. Only a draft practice is accepted:"
                                + " list_practice_drafts lists them. A practice that you tried has review history, so"
                                + " remove_practice refuses it: stop it as above instead. A practice for a team board reviews a team's boards only when that"
                                + " team's review setup offers it."),
                INPUT_SCHEMA,
                OUTPUT_SCHEMA,
                McpTools.Effect.ADDS);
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
        boolean tried = drafts.activate(
                WorkspaceContextHolder.getContext(),
                slug,
                McpTools.optionalString(arguments, "expectedVersionId").orElse(null));
        return McpTools.result(new Result(slug, "ACTIVE", "OFF", tried, tried ? null : UNTRIED));
    }

    record Result(
            String slug,
            String state,
            String feedbackMode,
            boolean tried,
            @Nullable String warning) {}
}
