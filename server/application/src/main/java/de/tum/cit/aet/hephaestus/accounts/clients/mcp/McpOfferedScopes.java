package de.tum.cit.aet.hephaestus.accounts.clients.mcp;

import de.tum.cit.aet.hephaestus.accounts.signin.grants.McpScope;
import java.util.List;

/** The scopes that a client can ask for: those that a tool needs, so no permission is offered that gives nothing. */
public interface McpOfferedScopes {
    List<McpScope> offered();
}
