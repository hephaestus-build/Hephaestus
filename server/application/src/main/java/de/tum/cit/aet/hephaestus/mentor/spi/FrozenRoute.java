package de.tum.cit.aet.hephaestus.mentor.spi;

/** The model route frozen for a board attempt and kept by every later claim. */
public record FrozenRoute(long workspaceId, ModelCatalog catalog, long modelId, long connectionId) {
    /** A route paid for by a workspace, to a model of either catalog. */
    public static FrozenRoute workspace(long workspaceId, ModelCatalog catalog, long modelId, long connectionId) {
        return new FrozenRoute(workspaceId, catalog, modelId, connectionId);
    }
}
