package de.tum.cit.aet.hephaestus.learning.catalog.mcp;

import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.learning.catalog.PracticeReleaseService;
import de.tum.cit.aet.hephaestus.learning.catalog.dto.PracticeReleaseTargetDTO;
import de.tum.cit.aet.hephaestus.learning.practice.CatalogOriginPresenter;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeCatalogController;
import de.tum.cit.aet.hephaestus.learning.practice.mcp.McpPracticeChanges;
import de.tum.cit.aet.hephaestus.learning.practice.mcp.McpProjections;
import de.tum.cit.aet.hephaestus.learning.version.PracticePublication.Channel;
import de.tum.cit.aet.hephaestus.learning.version.Publication.Expectation;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.validation.Validator;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** {@code reset_practice}: returns a catalog practice to its catalog version, as {@code PracticeCatalogController.reset} does. */
@Component
@McpToolFor(controller = PracticeCatalogController.class, method = "reset", scope = McpScope.PRACTICES_PUBLISH)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class ResetPracticeTool implements McpTool {

    private static final String INPUT_SCHEMA = """
            {"type": "object", "required": ["slug", "expectedVersionId", "resetEtag"], "additionalProperties": false,
             "properties": {"slug": {"type": "string", "pattern": "^[a-z0-9][a-z0-9-]{0,63}$"},
                            "expectedVersionId": {"type":"string","pattern":"^[1-9][0-9]{0,17}$"},
                            "expectation":{"type":"string","enum":["SAME","NEW"]}, "reason":{"type":"string","maxLength":1000},
                            "resetEtag": {"type": "string", "description": "The resetEtag that preview_practice_reset returned"}}}
            """;

    private final PracticeReleaseService releases;
    private final Validator validator;
    private final JsonMapper mapper;
    private final CatalogOriginPresenter presenter;
    private final McpSchema.Tool definition;

    ResetPracticeTool(
            PracticeReleaseService releases,
            CatalogOriginPresenter presenter,
            JsonMapper jsonMapper,
            Validator validator) {
        this.validator = validator;
        this.mapper = McpTools.withNulls(jsonMapper);
        this.releases = releases;
        this.presenter = presenter;
        this.definition = McpTools.writeTool(
                jsonMapper,
                new McpTools.Text(
                        "reset_practice",
                        "Reset a practice to the catalog",
                        "Returns a practice that came from the catalog to the catalog version that preview_practice_reset"
                                + " showed, and drops the workspace's changes to it. If the practice or the catalog changed"
                                + " since the preview, it changes nothing. It also moves the practice back into its"
                                + " catalog group. When needsExpectation is true, ask whether the expectation is the same"
                                + " and why. Restore the previous version and its package from version history."
                                + " Use move_practice_to_group to restore the previous group."),
                INPUT_SCHEMA,
                McpProjections.PRACTICE_SCHEMA,
                McpTools.Effect.REPLACES);
    }

    record Reset(
            String slug,
            String expectedVersionId,
            String resetEtag,
            @Nullable Expectation expectation,
            @Nullable String reason) {}

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_DEFINITION")
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        WorkspaceContext context = WorkspaceContextHolder.getContext();
        var answer = McpTools.input(mapper, validator, arguments, Reset.class);
        var reset = McpPracticeChanges.withoutContentOfConflicts(() -> releases.reset(
                context,
                new PracticeReleaseTargetDTO(
                        McpTools.requiredString(arguments, "slug"),
                        McpTools.requiredString(arguments, "expectedVersionId"),
                        answer.expectation(),
                        answer.reason()),
                EntityTagPrecondition.parse(McpTools.requiredString(arguments, "resetEtag")),
                Channel.MCP));
        return McpTools.result(McpProjections.Practice.afterPublication(presenter.present(context.id(), reset)));
    }
}
