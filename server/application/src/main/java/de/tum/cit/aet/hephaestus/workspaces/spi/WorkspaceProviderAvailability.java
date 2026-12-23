package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.Optional;

/**
 * Whether a new workspace can start with a tool now. The tool's adapter reads its own settings and answers, so
 * Workspaces lists the answers and names no tool. One implementation for each tool.
 */
public interface WorkspaceProviderAvailability {
    /** The tool that this answers for. */
    IntegrationKind kind();

    /**
     * The tool's address as the operator configured it. Empty when no new workspace can start with the tool: it is
     * turned off, or a setting is missing.
     */
    Optional<String> hintUrl();

    /** The address that the setup page shows and opens. */
    default Optional<String> setupUrl() {
        return hintUrl();
    }
}
