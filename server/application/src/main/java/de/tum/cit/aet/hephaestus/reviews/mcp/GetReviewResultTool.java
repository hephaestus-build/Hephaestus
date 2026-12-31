package de.tum.cit.aet.hephaestus.reviews.mcp;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.WorkReadAccess;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.PracticeReviewOutputController;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.ReviewResultDetails;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Component
@McpToolFor(controller = PracticeReviewOutputController.class, method = "result", scope = McpScope.PRACTICES_READ)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class GetReviewResultTool implements McpTool {
    private final ReviewResultDetails service;
    private final WorkReadAccess work;
    private final JsonMapper mapper;
    private final McpSchema.Tool definition;

    GetReviewResultTool(ReviewResultDetails service, WorkReadAccess work, JsonMapper mapper) {
        this.service = service;
        this.work = work;
        this.mapper = mapper;
        this.definition = McpTools.readTool(
                mapper,
                "get_review_result",
                "Get review result",
                "Returns one result with its practice version, problems, marks and evidence. Match problemId to"
                        + " problems[].id."
                        + McpTools.DETAIL_PAGING
                        + McpTools.OUTSIDE_TEXT,
                """
                {"type":"object","additionalProperties":false,"required":["resultId"],
                  "properties":{"resultId":{"type":"string","format":"uuid"},"cursor":{"type":"string","minLength":66,"maxLength":75}}}
                """,
                """
                {"type":"object","description":"id, reviewId, outcome, practiceVersionId, problems, evidence and marks. Large answers return json and optional nextCursor."}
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
        var result = service.result(ws, McpTools.requiredId(arguments, "resultId"), account);
        var fields = McpTools.fields(mapper, result);
        // A result can also back private feedback. Follow only the links found by the shared feedback read.
        fields.keySet()
                .retainAll(Set.of(
                        "id",
                        "reviewId",
                        "item",
                        "practiceSlug",
                        "practiceName",
                        "practiceVersionId",
                        "practiceVersionNumber",
                        "outcome",
                        "severity",
                        "summary",
                        "explanation",
                        "recordedAt",
                        "currentness",
                        "capturedAt",
                        "markedIncorrectAt",
                        "acceptedAt",
                        "evidence",
                        "notRead",
                        "problems",
                        "example",
                        "coverage",
                        "evidenceHidden",
                        "marks"));
        work.requireReadable(
                ws,
                Set.of(new WorkReadAccess.Reviewed(
                        result.reviewId(), Long.parseLong(result.item().id()))),
                account);
        return McpTools.detail(mapper, fields, arguments);
    }
}
