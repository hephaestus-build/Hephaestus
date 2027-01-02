package de.tum.cit.aet.hephaestus.context.actions.outbox;

import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** An adapter whose actions write through a connection that an admin or the provider can pause. */
public interface ToolActionAdapter extends ActionAdapter {
    /**
     * Whether the connection that the action writes through is paused. The action then waits and spends no
     * attempt. The executor asks where it asks {@link #whileInactive}, and only when that answer lets the action run.
     */
    boolean toolPaused(@Nullable Long workspaceId, JsonNode payload);
}
