package de.tum.cit.aet.hephaestus.reviews.history.mcp;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runs.WorkReadAccess;
import de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput.PracticeReviewOutputController;
import de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput.ReviewCheckDetails;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Component
@McpToolFor(controller = PracticeReviewOutputController.class, method = "check", scope = McpScope.PRACTICES_READ)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class GetReviewCheckTool implements McpTool {
    private final ReviewCheckDetails service;
    private final WorkReadAccess work;
    private final JsonMapper mapper;
    private final McpSchema.Tool definition;

    GetReviewCheckTool(ReviewCheckDetails service, WorkReadAccess work, JsonMapper mapper) {
        this.service = service;
        this.work = work;
        this.mapper = mapper;
        this.definition = McpTools.readTool(
                mapper,
                "get_review_check",
                "Get review check",
                "Returns one check with its practice version, problems, marks and evidence. Match problemId to"
                        + " problems[].id."
                        + McpTools.DETAIL_PAGING
                        + McpTools.OUTSIDE_TEXT,
                """
                {"type":"object","additionalProperties":false,"required":["checkId"],
                  "properties":{"checkId":{"type":"string","format":"uuid"},"cursor":{"type":"string","minLength":66,"maxLength":75}}}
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
        var check = service.check(ws, McpTools.requiredId(arguments, "checkId"), account);
        var fields = McpTools.fields(mapper, check);
        // A check can also back private feedback. Follow only the links found by the shared feedback read.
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
                        check.reviewId(), Long.parseLong(check.item().id()))),
                account);
        return McpTools.detail(mapper, fields, arguments);
    }
}
