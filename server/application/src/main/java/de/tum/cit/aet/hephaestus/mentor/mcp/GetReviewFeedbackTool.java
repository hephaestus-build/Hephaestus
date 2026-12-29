package de.tum.cit.aet.hephaestus.mentor.mcp;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackReadService;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackReviewController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.WorkReadAccess;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Component
@McpToolFor(controller = FeedbackReviewController.class, method = "detail", scope = McpScope.PRACTICES_READ)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class GetReviewFeedbackTool implements McpTool {
    private final FeedbackReadService service;
    private final WorkReadAccess work;

    private final JsonMapper mapper;
    private final McpSchema.Tool definition;

    GetReviewFeedbackTool(FeedbackReadService service, WorkReadAccess work, JsonMapper mapper) {
        this.service = service;
        this.work = work;

        this.mapper = mapper;
        this.definition = McpTools.readTool(
                mapper,
                "get_review_feedback",
                "Get review feedback",
                "Returns feedback, the latest answer open to admins and the results behind it. Pass each"
                        + " basis[].resultId to get_review_result and match its problemId when present. A missing"
                        + " answer does not imply agreement."
                        + " For a large answer, repeat with offset set to nextOffset and join the json strings in order."
                        + McpTools.OUTSIDE_TEXT,
                """
                {"type":"object","additionalProperties":false,"required":["feedbackId"],
                  "properties":{"feedbackId":{"type":"string","format":"uuid"},"offset":{"type":"integer","minimum":0}}}
                """,
                """
                {"type":"object","description":"id, reviewId, destination, body, response and basis with resultId and optional problemId. Large answers return json and optional nextOffset."}
                """);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireWorkspaceAdminMembership
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        long ws = WorkspaceContextHolder.getContext().id();
        long account = SecurityUtils.getCurrentAccountId()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        var feedback = service.detail(ws, McpTools.requiredId(arguments, "feedbackId"));
        var items = new HashSet<Long>();
        if (feedback.item() != null) items.add(Long.parseLong(feedback.item().id()));
        feedback.basis()
                .forEach(source ->
                        items.add(Long.parseLong(source.result().item().id())));
        work.requireReadable(ws, items, account);
        var fields = McpTools.fields(mapper, feedback);
        fields.keySet()
                .retainAll(Set.of(
                        "id",
                        "reviewId",
                        "item",
                        "destination",
                        "state",
                        "withdrawn",
                        "textHidden",
                        "body",
                        "response",
                        "basis"));
        return McpTools.detail(mapper, fields, McpTools.optionalInt(arguments, "offset", 0));
    }
}
