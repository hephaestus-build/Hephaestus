package de.tum.cit.aet.hephaestus.evaluation.runs;

import de.tum.cit.aet.hephaestus.accounts.clients.authorization.McpResources;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.signin.grants.McpCallGrant;
import de.tum.cit.aet.hephaestus.accounts.signin.grants.McpClientGrant;
import de.tum.cit.aet.hephaestus.accounts.signin.grants.McpClientGrantRepository;
import de.tum.cit.aet.hephaestus.accounts.signin.grants.McpScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.McpToolCalls;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

record TrialToolCalls(List<McpTool> tools, JsonMapper mapper) {
    static void clear() {
        WorkspaceContextHolder.clearContext();
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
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

    /** As {@link #asAdmin}, with the stored grant that a tool reads again before it shows the result of a trial. */
    static void asAdminOfAConnectedClient(
            Scenario scenario, long accountId, McpClientGrantRepository grants, McpResources resources) {
        asAdmin(scenario, accountId);
        var workspace = scenario.workspace();
        String resource = resources.resourceFor(workspace.getWorkspaceSlug());
        var session = UUID.randomUUID();
        var grant = new McpClientGrant(
                UUID.randomUUID(),
                workspace.getId(),
                accountId,
                "https://client.example/metadata.json",
                "Client",
                "https://client.example/callback",
                resource,
                McpScope.format(List.of(McpScope.PRACTICES_WRITE)),
                "challenge",
                null,
                Instant.now().plus(Duration.ofHours(1)));
        grant.activate(session, Instant.now());
        grants.save(grant);
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("token")
                        .header("alg", "none")
                        .subject(Long.toString(accountId))
                        .audience(List.of(resource))
                        .claim("sid", session.toString())
                        .jti(UUID.randomUUID().toString())
                        .build()));
        var request = new MockHttpServletRequest();
        request.setAttribute(
                McpCallGrant.ATTRIBUTE,
                new McpCallGrant(workspace.getId(), grant.getId(), grant.allowedScopes(), null));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    /** The answer with its null fields, as the MCP server writes it. */
    JsonNode call(String name, Map<String, Object> arguments) {
        return McpTools.withNulls(mapper).valueToTree(McpToolCalls.call(tools, name, arguments));
    }

    List<String> listed(Map<String, Object> arguments) {
        return call("list_reviews", arguments)
                .get("reviews")
                .valueStream()
                .map(review -> review.get("id").asString())
                .toList();
    }
}
