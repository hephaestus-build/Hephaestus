package de.tum.cit.aet.hephaestus.learning.practice.mcp;

import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.learning.practice.CatalogOriginPresenter;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeCatalogController;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeService;
import de.tum.cit.aet.hephaestus.learning.practice.dto.UpdatePracticeRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.validation.Validator;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@code update_practice}: changes some fields of a practice's definition, as {@code PracticeCatalogController.update}
 * saves a whole definition. The service checks the expected version and keeps criteria edits beside it (ADR 0118).
 */
@Component
@McpToolFor(controller = PracticeCatalogController.class, method = "update", scope = McpScope.PRACTICES_WRITE)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class UpdatePracticeTool implements McpTool {

    private static final String INPUT_SCHEMA = """
            {"type": "object", "required": ["slug", "expectedVersionId", "definition"], "additionalProperties": false,
             "properties": {
               "slug": {"type": "string", "pattern": "^[a-z0-9][a-z0-9-]{0,63}$"},
               "expectedVersionId": {"type": "string", "pattern": "^[1-9][0-9]*$", "description": "The expectedVersionId that get_practice returned"},
               "definition": {"type": "object", "minProperties": 1,
                 "description": "Only the top-level definition fields to change, each with its whole new value, in the shape that get_practice returns. script must be null: to check the work with a program, save a folder with a workflow package"}}}
            """;

    private final PracticeService practices;
    private final CatalogOriginPresenter presenter;
    private final JsonMapper jsonMapper;
    private final Validator validator;
    private final McpSchema.Tool definition;

    UpdatePracticeTool(
            PracticeService practices, CatalogOriginPresenter presenter, JsonMapper jsonMapper, Validator validator) {
        this.practices = practices;
        this.presenter = presenter;
        this.jsonMapper = McpTools.withNulls(jsonMapper);
        this.validator = validator;
        this.definition = McpTools.writeTool(
                jsonMapper,
                new McpTools.Text(
                        "update_practice",
                        "Change a practice",
                        "Changes to the name, guidance.whyItMatters, criteria, evidence, applicability, attribution"
                                + " or reviewedBy save the whole edit beside the current version."
                                + " Pass proposedVersionId as practiceVersionId to try_practice. It is null when the edit"
                                + " applied directly; an earlier saved edit then stays, and"
                                + " list_practice_proposals lists it."
                                + " Publish it with publish_practice and choose it with use_practice_version, or an admin"
                                + " does that in Practice setup. The current version stays in use until then. The saved edit takes the next"
                                + " version number, so the next version in use can skip a number. Other edits apply directly. Name"
                                + " the expectedVersionId from get_practice; if the practice changed since, nothing is saved."
                                + " Set reviewedBy.by to NOBODY, with humanReason null and the current limits, when"
                                + " nobody reviews the practice: it keeps its reads and limits unused. A change of reviewedBy.by alone"
                                + " needs no trial. Go back from NOBODY with use_practice_version and the earlier version."
                                + " To pause a practice without changing it, use set_practice_state."),
                INPUT_SCHEMA,
                McpProjections.PRACTICE_SCHEMA,
                McpTools.Effect.CHANGES);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_DEFINITION")
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        WorkspaceContext context = WorkspaceContextHolder.getContext();
        String slug = McpTools.requiredString(arguments, "slug");
        if (!(arguments.get("definition") instanceof Map<?, ?> changes) || changes.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Name at least one definition field to change.");
        }
        var current = presenter
                .present(context.id(), practices.getPractice(context, slug))
                .currentVersion()
                .definition();
        ObjectNode merged = current == null ? jsonMapper.createObjectNode() : jsonMapper.valueToTree(current);
        changes.forEach((field, value) -> merged.set(String.valueOf(field), jsonMapper.valueToTree(value)));
        var input = McpTools.input(
                jsonMapper,
                validator,
                Map.of(
                        "definition",
                        merged,
                        "expectedVersionId",
                        McpTools.requiredString(arguments, "expectedVersionId")),
                UpdatePracticeRequestDTO.class);
        var edit = practices.updateFromClient(context, slug, input);
        return McpTools.result(
                McpProjections.Practice.of(presenter.present(context.id(), edit.practice()), edit.proposedVersionId()));
    }
}
