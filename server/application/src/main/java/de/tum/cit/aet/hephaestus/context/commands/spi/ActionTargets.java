package de.tum.cit.aet.hephaestus.context.commands.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import java.util.Optional;

/** Where the tool keeps a piece of work of a workspace. Both ways read the database only. */
public interface ActionTargets {
    /**
     * How the declared actions name the work of an item. The work of a review is its pull request. Empty when the item
     * is removed, when the workspace no longer follows its repository, and for work that has no such name.
     */
    Optional<Address> address(long workspaceId, long itemId);

    /** The work that an action names, at the place that it has now. Empty in the same cases as {@link #address}. */
    Optional<Located> locate(long workspaceId, long connectionId, String kind, String item);

    /**
     * @param kind the kind of the work, as a declaration names it
     * @param item the key of the work in the tool. It holds no path and no name
     */
    record Address(IntegrationKind tool, long connectionId, String kind, String item) {}

    /**
     * @param itemId the id of the work in Hephaestus
     * @param serverUrl the address of the server that owns the work
     * @param subject the path and the number of the work, as the tool writes them
     * @param nativeId the tool's own id of the work, which proves that the number still names it
     */
    record Located(long itemId, String serverUrl, String subject, long nativeId) {}
}
