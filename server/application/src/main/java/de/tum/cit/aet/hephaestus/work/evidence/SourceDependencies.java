package de.tum.cit.aet.hephaestus.work.evidence;

import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;

/** Erasure can resolve these keys after the source content and its last grant are gone. */
public final class SourceDependencies {
    private SourceDependencies() {}

    /** Use the workspace item ID, never the provider or mirror row ID. */
    public static String item(long workspaceId, long itemId) {
        return key("item", workspaceId, itemId).hex();
    }

    /** Retire an import without enumerating the connection's items. */
    public static String connection(long workspaceId, long connectionId, String tool) {
        if (tool.isBlank()) throw new IllegalArgumentException("Missing source tool");
        return key("connection", workspaceId, connectionId).add(tool).hex();
    }

    private static CanonicalDigest key(String kind, long workspaceId, long id) {
        if (workspaceId <= 0 || id <= 0) throw new IllegalArgumentException("Invalid source identity");
        return new CanonicalDigest()
                .add("work.evidence")
                .add(kind)
                .add(Long.toString(workspaceId))
                .add(Long.toString(id));
    }
}
