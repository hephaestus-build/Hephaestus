package de.tum.cit.aet.hephaestus.accounts.mcp;

import org.springframework.web.servlet.function.HandlerFilterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/** Check the workspace grant before dispatch and challenge a read-only client that calls a write tool. */
public interface McpRequestGuard extends HandlerFilterFunction<ServerResponse, ServerResponse> {
    ServerResponse insufficientWriteScope(String slug);
}
