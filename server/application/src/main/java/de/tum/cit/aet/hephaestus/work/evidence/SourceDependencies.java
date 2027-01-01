package de.tum.cit.aet.hephaestus.work.evidence;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.util.Locale;

/** Erasure can resolve these keys after the source content and its last grant are gone. */
public final class SourceDependencies {
    private SourceDependencies() {}

    /** Use the workspace item ID, never the provider or mirror row ID. */
    public static String item(long workspaceId, long itemId) {
        return key("item", workspaceId, itemId).hex();
    }

    /** A later import on the same connection cannot keep the earlier one's evidence. */
    public static String itemImport(long workspaceId, long importId) {
        return key("import", workspaceId, importId).hex();
    }

    /** Retire an import without enumerating the connection's items. */
    public static String connection(long workspaceId, long connectionId, String tool) {
        if (tool.isBlank()) throw new IllegalArgumentException("Missing source tool");
        return key("connection", workspaceId, connectionId).add(tool.toLowerCase(Locale.ROOT)).hex();
    }

    /** A sender deletes all their versions of one board. Other senders keep theirs. */
    public static String boardSender(long workspaceId, long workId, long accountId) {
        if (accountId <= 0) throw new IllegalArgumentException("Invalid board sender");
        return key("board-sender", workspaceId, workId)
                .add(Long.toString(accountId))
                .hex();
    }

    /** A person whose words are in the copy. It holds before the person has an account and after a link changes. */
    public static String writer(PersonIdentity identity) {
        return new CanonicalDigest()
                .add("work.evidence")
                .add("writer")
                .add(Long.toString(identity.providerId()))
                .add(identity.subject())
                .addNullable(identity.teamId())
                .hex();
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
