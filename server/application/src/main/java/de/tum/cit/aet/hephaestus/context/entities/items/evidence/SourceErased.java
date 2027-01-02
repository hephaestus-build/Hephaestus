package de.tum.cit.aet.hephaestus.context.entities.items.evidence;

/** Publish in the source erasure transaction. The key is one of {@link SourceOperations.Snapshot#dependencies()}. */
public record SourceErased(long workspaceId, String dependency) {
    public SourceErased {
        if (workspaceId <= 0 || dependency.isBlank()) throw new IllegalArgumentException("Invalid dependency");
    }
}
