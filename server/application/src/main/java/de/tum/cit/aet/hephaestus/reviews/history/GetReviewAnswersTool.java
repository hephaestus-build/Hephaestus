package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountStandings;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.signin.grants.McpScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
@McpToolFor(controller = ReviewAnswersController.class, method = "answers", scope = McpScope.PRACTICES_READ)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class GetReviewAnswersTool implements McpTool {
    private final ReviewAnswersService answers;
    private final ReviewAnswersRepository rows;
    private final AccountStandings accounts;
    private final JsonMapper mapper;
    private final McpSchema.Tool definition;

    GetReviewAnswersTool(
            ReviewAnswersService answers, ReviewAnswersRepository rows, AccountStandings accounts, JsonMapper mapper) {
        this.answers = answers;
        this.rows = rows;
        this.accounts = accounts;
        this.mapper = mapper;
        this.definition = McpTools.readTool(
                mapper,
                "get_review_answers",
                "Get review answers",
                "Returns each question of a review with its answers and evidence, the work without an answer and why,"
                        + " the findings, and what people said against them. Both lists are empty when the workflow asks"
                        + " no questions."
                        + McpTools.DETAIL_PAGING
                        + McpTools.OUTSIDE_TEXT,
                """
                {"type":"object","additionalProperties":false,"required":["reviewId"],
                  "properties":{"reviewId":{"type":"string","format":"uuid"},"cursor":{"type":"string","minLength":66,"maxLength":75}}}
                """,
                """
                {"type":"object","description":"criteria and findings, as the page of the review shows them. Large answers return json and optional nextCursor."}
                """);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        var review = McpTools.requiredId(arguments, "reviewId");
        long account = SecurityUtils.getCurrentAccountId()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        long workspace = WorkspaceContextHolder.getContext().id();
        ObjectNode said = mapper.valueToTree(answers.read(workspace, account, review));
        leaveOutWordsWithNoAi(workspace, said);
        return McpTools.detail(mapper, McpTools.fields(mapper, said), arguments);
    }

    /** The client gives its AI model what it reads. The dispute and its decision stay, without words and name. */
    private void leaveOutWordsWithNoAi(long workspace, ObjectNode said) {
        var disputes = new HashMap<UUID, List<ObjectNode>>();
        for (var list : said.findValues("disputes"))
            for (var dispute : list)
                disputes.computeIfAbsent(UUID.fromString(dispute.path("id").asString()), _ -> new ArrayList<>())
                        .add((ObjectNode) dispute);
        var writers = rows.writers(workspace, disputes.keySet());
        var silent = accounts.withNoAi(writers.values().stream()
                .flatMap(one -> Stream.of(one.author(), one.decider()))
                .filter(Objects::nonNull)
                .collect(Collectors.toSet()));
        writers.forEach((id, one) -> {
            for (var dispute : Objects.requireNonNull(disputes.get(id))) {
                if (one.author() != null && silent.contains(one.author())) {
                    dispute.putNull("reason");
                    dispute.putNull("author");
                }
                if (one.decider() != null && silent.contains(one.decider())) dispute.putNull("decisionReason");
            }
        });
    }
}
