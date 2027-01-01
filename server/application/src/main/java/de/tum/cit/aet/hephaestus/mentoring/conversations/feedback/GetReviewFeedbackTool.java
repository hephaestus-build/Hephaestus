package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runs.WorkReadAccess;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckReaders;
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
    private final CheckReaders readers;
    private final WorkReadAccess work;
    private final JsonMapper mapper;
    private final McpSchema.Tool definition;

    GetReviewFeedbackTool(FeedbackReadService service, CheckReaders readers, WorkReadAccess work, JsonMapper mapper) {
        this.service = service;
        this.readers = readers;
        this.work = work;
        this.mapper = mapper;
        this.definition = McpTools.readTool(
                mapper,
                "get_review_feedback",
                "Get review feedback",
                "Returns feedback, the latest answer open to admins and the checks behind it. Pass each"
                        + " basis[].checkId to get_review_check and match its problemId when present. A missing"
                        + " answer does not imply agreement."
                        + McpTools.DETAIL_PAGING
                        + McpTools.OUTSIDE_TEXT,
                """
                {"type":"object","additionalProperties":false,"required":["feedbackId"],
                  "properties":{"feedbackId":{"type":"string","format":"uuid"},"cursor":{"type":"string","minLength":66,"maxLength":75}}}
                """,
                """
                {"type":"object","description":"id, reviewId, destination, body, response and basis with checkId and optional problemId. Large answers return json and optional nextCursor."}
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
        var id = McpTools.requiredId(arguments, "feedbackId");
        var feedback = readers.withQuotes(ws, account, access -> service.detail(ws, id, access));
        var items = new HashSet<WorkReadAccess.Reviewed>();
        feedback.basis()
                .forEach(source -> items.add(new WorkReadAccess.Reviewed(
                        source.check().reviewId(),
                        Long.parseLong(source.check().item().id()))));
        if (feedback.item() != null) {
            long item = Long.parseLong(feedback.item().id());
            if (items.stream().noneMatch(entry -> entry.itemId() == item))
                items.add(new WorkReadAccess.Reviewed(null, item));
        }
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
        return McpTools.detail(mapper, fields, arguments);
    }
}
