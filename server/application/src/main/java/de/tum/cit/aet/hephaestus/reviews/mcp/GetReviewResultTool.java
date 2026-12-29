package de.tum.cit.aet.hephaestus.reviews.mcp;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.WorkReadAccess;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.PracticeReviewOutputController;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.ReviewResultQueryService;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepQuery;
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
    private final ReviewResultQueryService service;
    private final WorkReadAccess work;
    private final ReviewStepQuery steps;
    private final JsonMapper mapper;
    private final McpSchema.Tool definition;

    GetReviewResultTool(
            ReviewResultQueryService service, WorkReadAccess work, ReviewStepQuery steps, JsonMapper mapper) {
        this.service = service;
        this.work = work;
        this.steps = steps;
        this.mapper = mapper;
        this.definition = McpTools.readTool(
                mapper,
                "get_review_result",
                "Get review result",
                "Returns one result with its practice version, problems, marks and evidence. Match problemId to"
                        + " problems[].id. Read the citations for the quote. Pass reviewId and callId as reviewId and stepId"
                        + " to get_review_step. An absent callId means the deciding step is unknown or hidden."
                        + " For a large answer, repeat with offset set to nextOffset and join the json strings in order."
                        + McpTools.OUTSIDE_TEXT,
                """
                {"type":"object","additionalProperties":false,"required":["resultId"],
                  "properties":{"resultId":{"type":"string","format":"uuid"},"offset":{"type":"integer","minimum":0}}}
                """,
                """
                {"type":"object","description":"id, reviewId, outcome, practiceVersionId, problems, evidence, marks and optional callId. Large answers return json and optional nextOffset."}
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
        var result = service.get(ws, McpTools.requiredId(arguments, "resultId"));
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
        if (!result.evidenceHidden()) steps.decision(ws, result.id()).ifPresent(id -> fields.put("callId", id));
        work.requireReadable(ws, Set.of(Long.parseLong(result.item().id())), account);
        return McpTools.detail(mapper, fields, McpTools.optionalInt(arguments, "offset", 0));
    }
}
