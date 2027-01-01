package de.tum.cit.aet.hephaestus.context.commands.spi;

/** Which documents a workspace follows. The key of a connection can reach more. */
public interface FollowedDocuments {
    /**
     * Whether the document is published and in a collection that the workspace selected.
     *
     * @param document the id of the document in its tool
     */
    boolean follows(long workspaceId, long connectionId, String document);
}
