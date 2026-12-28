package de.tum.cit.aet.hephaestus.work.spi;

public interface CollectionReadiness {
    State forConnection(long workspaceId, long connectionId);

    record State(boolean selected, boolean firstRead, boolean failed) {}
}
