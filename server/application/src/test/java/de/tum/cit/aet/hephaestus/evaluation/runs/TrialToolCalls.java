package de.tum.cit.aet.hephaestus.evaluation.runs;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.McpToolCalls;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

record TrialToolCalls(List<McpTool> tools, ObjectMapper mapper) {
    static void clear() {
        WorkspaceContextHolder.clearContext();
        SecurityContextHolder.clearContext();
    }

    /** The context that the MCP endpoint sets for a workspace admin before a tool runs. */
    static void asAdmin(Scenario scenario, long accountId) {
        WorkspaceContextHolder.setContext(
                WorkspaceContext.fromWorkspace(scenario.workspace(), Set.of(WorkspaceRole.ADMIN), null));
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("token")
                        .header("alg", "none")
                        .subject(Long.toString(accountId))
                        .jti(UUID.randomUUID().toString())
                        .build()));
    }

    JsonNode call(String name, Map<String, Object> arguments) {
        return mapper.valueToTree(McpToolCalls.call(tools, name, arguments));
    }

    List<String> listed(Map<String, Object> arguments) {
        return call("list_reviews", arguments)
                .get("reviews")
                .valueStream()
                .map(review -> review.get("id").asString())
                .toList();
    }
}
