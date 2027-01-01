package de.tum.cit.aet.hephaestus.learning.catalog.mcp;

import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.learning.catalog.PracticeReleaseController;
import de.tum.cit.aet.hephaestus.learning.catalog.PracticeReleaseService;
import de.tum.cit.aet.hephaestus.learning.catalog.dto.AcceptPracticeReleaseRequestDTO;
import de.tum.cit.aet.hephaestus.learning.practice.CatalogOriginPresenter;
import de.tum.cit.aet.hephaestus.learning.practice.mcp.McpPracticeChanges;
import de.tum.cit.aet.hephaestus.learning.practice.mcp.McpProjections;
import de.tum.cit.aet.hephaestus.learning.version.PracticePublication.Channel;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import jakarta.validation.constraints.NotNull;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@McpToolFor(controller = PracticeReleaseController.class, method = "accept", scope = McpScope.PRACTICES_PUBLISH)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class AcceptPracticeReleaseTool implements McpTool {
    record Input(
            @NotNull String slug,
            @Valid @NotNull AcceptPracticeReleaseRequestDTO selection,
            @NotNull String etag) {}

    private static final String INPUT = """
        {"type":"object","required":["slug","selection","etag"],"additionalProperties":false,"properties":{"slug":{"type":"string"},"etag":{"type":"string"},
         "selection":{"type":"object","required":["choices","workflowChoice","targets"],"additionalProperties":false,
         "properties":{%s,"confirmNotTested":{"type":"boolean"}}}}}
        """.formatted(ReleaseSchemas.SELECTION);
    private final PracticeReleaseService releases;
    private final McpSchema.Tool definition;
    private final Validator validator;
    private final JsonMapper mapper;
    private final CatalogOriginPresenter presenter;

    AcceptPracticeReleaseTool(
            PracticeReleaseService releases, JsonMapper json, Validator validator, CatalogOriginPresenter presenter) {
        this.releases = releases;
        this.mapper = McpTools.withNulls(json);
        this.validator = validator;
        this.presenter = presenter;
        this.definition = McpTools.writeTool(
                json,
                new McpTools.Text(
                        "accept_practice_release",
                        "Accept a practice release",
                        "Use the previewed choices and versions. Ask for the expectation and reason for each changed check. Set confirmNotTested only after confirmation. Restore an earlier version from version history."),
                INPUT,
                """
        {"type":"object","required":["practices"],"additionalProperties":false,"properties":{"practices":{"type":"array","items":%s}}}
        """.formatted(McpProjections.PRACTICE_SCHEMA),
                McpTools.Effect.REPLACES);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_DEFINITION")
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        var ctx = WorkspaceContextHolder.getContext();
        var input = McpTools.input(mapper, validator, arguments, Input.class);
        var saved = McpPracticeChanges.withoutContentOfConflicts(() -> releases.accept(
                ctx, input.slug(), EntityTagPrecondition.parse(input.etag()), input.selection(), Channel.MCP));
        return McpTools.result(Map.of(
                "practices",
                presenter.presentPractices(ctx.id(), saved).stream()
                        .map(McpProjections.Practice::afterPublication)
                        .toList()));
    }
}
