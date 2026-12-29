package de.tum.cit.aet.hephaestus.connections.contract;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * A delivery to one workspace, or an installation delivery without a workspace.
 *
 * @param connection null if the tool stores no proof. Only workspaceId says whether the event is for an installation.
 */
public record Event(
        String tool,
        String name,
        @Nullable Long workspaceId,
        Instant receivedAt,
        String content,
        @Nullable Connection connection) {

    /** A reference issued by Connections after it proves the delivery. */
    public interface Connection {}

    @Override
    public String toString() {
        return "Event[tool=" + tool + ", name=" + name + ", workspaceId=" + workspaceId + ", receivedAt=" + receivedAt
                + "]";
    }
}
