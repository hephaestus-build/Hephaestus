package de.tum.cit.aet.hephaestus.accounts.clients.mcp;

import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpScope;
import org.springframework.web.servlet.function.HandlerFilterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/** Check the workspace grant before dispatch and challenge a client that calls a tool whose scope it lacks. */
public interface McpRequestGuard extends HandlerFilterFunction<ServerResponse, ServerResponse> {
    ServerResponse insufficientScope(String slug, McpScope needed);
}
