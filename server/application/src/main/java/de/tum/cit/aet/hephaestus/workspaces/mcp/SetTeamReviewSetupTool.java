package de.tum.cit.aet.hephaestus.workspaces.mcp;

import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspaces.review.setup.OfferTeamReviewSetupRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.review.setup.TeamReviewSetupController;
import de.tum.cit.aet.hephaestus.workspaces.review.setup.TeamReviewSetupService;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.validation.Validator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code set_team_review_setup}: offers a team project a set of practices as its review setup, as
 * {@code TeamReviewSetupController.offer} does. The client names practices by slug and sends no request key:
 * {@code TeamReviewSetupService.set} reads the slugs in this workspace and makes the offer under the team's lock, so a
 * repeated call offers nothing new (ADR 0110, update of 2026-12-17).
 */
@Component
@McpToolFor(controller = TeamReviewSetupController.class, method = "offer", scope = McpScope.PRACTICES_WRITE)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class SetTeamReviewSetupTool implements McpTool {

    static final String NO_TEAM = "This workspace has no team project with this teamId, or the team mentor is off."
            + " list_team_projects lists the team projects, or says why there are none.";

    private static final String INPUT_SCHEMA = """
            {"type": "object", "required": ["teamId", "practiceSlugs"], "additionalProperties": false,
             "properties": {
               "teamId": {"type": "string", "format": "uuid", "description": "The teamId from list_team_projects"},
               "practiceSlugs": {"type": "array", "minItems": 1, "maxItems": 20, "uniqueItems": true,
                 "description": "Every practice of the new set, by the slug that list_practices gives",
                 "items": {"type": "string", "pattern": "^[a-z0-9][a-z0-9-]{0,63}$"}}}}
            """;

    private static final String OUTPUT_SCHEMA = """
            {"type": "object", "required": ["setupId", "practiceSlugs"], "additionalProperties": false,
             "properties": {
               "setupId": {"type": "string", "format": "uuid", "description": "The team's review setup now"},
               "practiceSlugs": {"type": "array", "items": {"type": "string"},
                 "description": "The practices that the setup names, sorted"}}}
            """;

    private final TeamReviewSetupService teamSetups;
    private final Validator validator;
    private final McpSchema.Tool definition;

    SetTeamReviewSetupTool(TeamReviewSetupService teamSetups, Validator validator, JsonMapper jsonMapper) {
        this.teamSetups = teamSetups;
        this.validator = validator;
        this.definition = McpTools.writeTool(
                jsonMapper,
                new McpTools.Text(
                        "set_team_review_setup",
                        "Set a team's review setup",
                        "Sets the practices that review a team project's work: the team's review setup. Each call"
                                + " replaces the team's whole set with practiceSlugs, so name every practice that the"
                                + " team keeps. A review that already started keeps its setup. All practices must"
                                + " review the same item kind, the kind of a team's board or other team work:"
                                + " list_practices gives each practice's kind. Hephaestus must review each practice"
                                + " when you set it: see reviewedBy in list_practices. So a call that sets an earlier"
                                + " set again, or the team's current set, is refused while one of its practices is"
                                + " stopped. Later, a review request of the team reviews"
                                + " the practices of the setup that Hephaestus reviews at that time. A practice that"
                                + " you stop stays in the setup, and when you start it again, the next request"
                                + " includes it without a new call. If Hephaestus reviews none of them, the request"
                                + " is refused, and the reason names the stopped practices. list_team_projects gives"
                                + " the teamId and the current reviewSetup. list_practices gives the slugs. A call"
                                + " with the set that the team has now changes nothing while Hephaestus reviews all of"
                                + " its practices. remove_team_review_setup"
                                + " removes the setup."),
                INPUT_SCHEMA,
                OUTPUT_SCHEMA,
                McpTools.Effect.CHANGES);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "TEAM_PROJECT")
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        long workspaceId = WorkspaceContextHolder.getContext().id();
        UUID teamId = teamId(arguments);
        List<String> slugs = arguments.get("practiceSlugs") instanceof List<?> named
                ? named.stream().map(String::valueOf).toList()
                : List.of();
        // The handler's request type holds the rule of 1 to 20 distinct practices. Check the slugs by their positions,
        // before any read.
        var positions = slugs.stream().map(slug -> slugs.indexOf(slug) + 1L).toList();
        if (!validator
                .validate(new OfferTeamReviewSetupRequestDTO(positions, UUID.randomUUID()))
                .isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "practiceSlugs must name 1 to 20 distinct practices.");
        }
        try {
            var setup = teamSetups.set(workspaceId, teamId, slugs);
            // The setup names exactly the practices of the request.
            return McpTools.result(
                    new Result(setup.id().toString(), slugs.stream().sorted().toList()));
        } catch (EntityNotFoundException missing) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, NO_TEAM, missing);
        } catch (ConcurrencyFailureException busy) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Another change got in the way. Try again.", busy);
        } catch (ResponseStatusException refused) {
            if (refused.getStatusCode().isSameCodeAs(HttpStatus.NOT_FOUND)) {
                // A slug that names no practice in use.
                throw new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        refused.getReason() + " list_practices lists the practices in use. Publish a draft and put"
                                + " it in use with use_practice_version first.",
                        refused);
            }
            throw refused;
        }
    }

    /** The team project's id; a value that is no id is refused as the handler refuses a malformed path. */
    static UUID teamId(Map<String, Object> arguments) {
        String value = McpTools.requiredString(arguments, "teamId");
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException malformed) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "teamId is not a team id. list_team_projects gives each teamId.",
                    malformed);
        }
    }

    record Result(String setupId, List<String> practiceSlugs) {}
}
