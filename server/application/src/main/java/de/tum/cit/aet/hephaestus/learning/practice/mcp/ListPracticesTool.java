package de.tum.cit.aet.hephaestus.learning.practice.mcp;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpScope;
import de.tum.cit.aet.hephaestus.learning.practice.CatalogOriginPresenter;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeCatalogController;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeService;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeState;
import de.tum.cit.aet.hephaestus.learning.practice.dto.PracticeDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code list_practices}: the workspace's practices, as {@code PracticeCatalogController.list} reads them, in pages
 * of 40, so that a workspace with many practices still fits a client's tool output (ADR 0110, Update 2026-11-30).
 */
@Component
@McpToolFor(controller = PracticeCatalogController.class, method = "list", scope = McpScope.PRACTICES_READ)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
public class ListPracticesTool implements McpTool {

    public static final int PAGE_SIZE = 40;

    private static final String INPUT_SCHEMA = """
            {"type": "object", "additionalProperties": false,
             "properties": {"page": {"type": "integer", "minimum": 0, "description": "Zero-based page of 40 practices, in their order on the page"}}}
            """;

    private static final String OUTPUT_SCHEMA = """
            {
              "type": "object",
              "required": ["practices", "page", "hasMore"],
              "additionalProperties": false,
              "properties": {
                "page": {"type": "integer"},
                "hasMore": {"type": "boolean"},
                "practices": {
                  "type": "array",
                  "items": {
                    "type": "object",
                    "required": ["slug", "name", "kind", "stopped", "groupSlug", "position", "versionNumber", "versionId", "reviewedBy", "feedbackMode"],
                    "additionalProperties": false,
                    "properties": {
                      "slug": {"type": "string"},
                      "name": {"type": ["string", "null"]},
                      "kind": {"type": "string", "description": "The item kind it reviews. create_practice lists each kind with its name"},
                      "stopped": {"type": "boolean", "description": "true: an admin stopped it. set_practice_state changes it"},
                      "groupSlug": {"type": ["string", "null"]},
                      "position": {"type": "integer"},
                      "versionNumber": {"type": "integer"},
                      "versionId": {"type": "string"},
                      "reviewedBy": {"type": ["string", "null"], "enum": ["HEPHAESTUS", "PEOPLE", "NOBODY", null]},
                      "feedbackMode": {
                        "type": "object",
                        "required": ["override", "effective", "source", "workCopyInEffect"],
                        "additionalProperties": false,
                        "properties": {
                          "override": {"type": ["string", "null"]},
                          "effective": {"type": "string"},
                          "source": {"type": "string"},
                          "workCopyInEffect": {"type": "boolean"}
                        }
                      }
                    }
                  }
                }
              }
            }
            """;

    private final PracticeService practices;
    private final CatalogOriginPresenter presenter;
    private final McpSchema.Tool definition;

    ListPracticesTool(PracticeService practices, CatalogOriginPresenter presenter, JsonMapper jsonMapper) {
        this.practices = practices;
        this.presenter = presenter;
        var mapper = new JacksonMcpJsonMapper(jsonMapper);
        this.definition = McpSchema.Tool.builder("list_practices", mapper, INPUT_SCHEMA)
                .title("List workspace practices")
                .description(
                        "Lists the practices of this workspace with whether each is stopped, its version, group, reviewer and feedback mode,"
                                + " 40 to a page. Read get_practice for the etag to pass to remove_practice.")
                .outputSchema(mapper, OUTPUT_SCHEMA)
                .annotations(new McpSchema.ToolAnnotations("List workspace practices", true, false, true, false, null))
                .build();
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        WorkspaceContext context = WorkspaceContextHolder.getContext();
        int page = Math.max(0, McpTools.optionalInt(arguments, "page", 0));
        List<Practice> rows = presenter.presentPractices(context.id(), practices.listPractices(context, null)).stream()
                .map(ListPracticesTool::row)
                .toList();
        return McpSchema.CallToolResult.builder()
                .structuredContent(page(rows, page))
                .build();
    }

    /** One page of the practices. A page past the end is empty and has no more. */
    public static Result page(List<Practice> rows, int page) {
        int from = (int) Math.min((long) page * PAGE_SIZE, rows.size());
        int to = Math.min(from + PAGE_SIZE, rows.size());
        return new Result(rows.subList(from, to), page, to < rows.size());
    }

    private static Practice row(PracticeDTO practice) {
        var version = practice.currentVersion();
        var definition = version.definition();
        var mode = practice.feedbackMode();
        return new Practice(
                practice.slug(),
                version.name(),
                practice.kind(),
                practice.state() == PracticeState.STOPPED,
                practice.groupSlug(),
                practice.position(),
                version.number(),
                version.id(),
                definition == null ? null : definition.reviewedBy().by().name(),
                new FeedbackMode(
                        mode.override() == null ? null : mode.override().name(),
                        mode.effective().name(),
                        mode.source().name(),
                        mode.workCopyInEffect()));
    }

    public record Result(List<Practice> practices, int page, boolean hasMore) {}

    public record Practice(
            String slug,
            @Nullable String name,
            String kind,
            boolean stopped,
            @Nullable String groupSlug,
            int position,
            int versionNumber,
            String versionId,
            @Nullable String reviewedBy,
            FeedbackMode feedbackMode) {}

    /**
     * A page holds whether a copy posts on the work, not the practice's own switch: 40 practices must fit the result
     * budget. get_practice holds the practice's own switch.
     */
    public record FeedbackMode(@Nullable String override, String effective, String source, boolean workCopyInEffect) {}
}
