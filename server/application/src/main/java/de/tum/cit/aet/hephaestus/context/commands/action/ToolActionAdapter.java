package de.tum.cit.aet.hephaestus.context.commands.action;

import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** An adapter whose actions write to a tool that its provider can pause, as GitHub does when it suspends the app. */
public interface ToolActionAdapter extends ActionAdapter {
    /**
     * Whether the provider paused the access to the tool that the action writes to. The action then waits and spends no
     * attempt. The executor asks where it asks {@link #whileInactive}, and only when that answer lets the action run.
     */
    boolean toolPaused(@Nullable Long workspaceId, JsonNode payload);
}
