package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountStandings;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.signin.grants.McpScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckReaders;
import de.tum.cit.aet.hephaestus.reviews.runs.WorkReadAccess;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.List;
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
    private final AccountStandings accounts;
    private final JsonMapper mapper;
    private final McpSchema.Tool definition;

    GetReviewFeedbackTool(
            FeedbackReadService service,
            CheckReaders readers,
            WorkReadAccess work,
            AccountStandings accounts,
            JsonMapper mapper) {
        this.service = service;
        this.readers = readers;
        this.work = work;
        this.accounts = accounts;
        this.mapper = mapper;
        this.definition = McpTools.readTool(
                mapper,
                "get_review_feedback",
                "Get review feedback",
                "Returns feedback, the latest answer open to admins and the finding behind it: its statement, its"
                        + " practices, and the questions whose answers it explains. A missing answer to the"
                        + " feedback does not imply agreement."
                        + McpTools.DETAIL_PAGING
                        + McpTools.OUTSIDE_TEXT,
                """
                {"type":"object","additionalProperties":false,"required":["feedbackId"],
                  "properties":{"feedbackId":{"type":"string","format":"uuid"},"cursor":{"type":"string","minLength":66,"maxLength":75}}}
                """,
                """
                {"type":"object","description":"id, reviewId, destination, body, response and finding with statement, practices and checks. Large answers return json and optional nextCursor."}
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
        // Without the item, nobody can check the reader's access to it.
        if (feedback.item() == null) throw new EntityNotFoundException("Feedback", id.toString());
        work.requireReadable(
                ws,
                Set.of(new WorkReadAccess.Reviewed(
                        feedback.reviewId(), Long.parseLong(feedback.item().id()))),
                account);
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
                        "finding"));
        var person = feedback.person();
        // The client gives its AI model what it reads.
        if (person != null
                && !accounts.withNoAi(List.of(Long.parseLong(person.accountId())))
                        .isEmpty()) fields.put("response", null);
        return McpTools.detail(mapper, fields, arguments);
    }
}
