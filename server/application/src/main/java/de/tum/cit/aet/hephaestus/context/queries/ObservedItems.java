package de.tum.cit.aet.hephaestus.context.queries;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import java.util.Optional;
import java.util.Set;

/** An item can remain after a connection stops supplying it. */
public interface ObservedItems {
    record Selected(String provider, Optional<Long> connection) {}

    /** The name of the place where people talk about this item: its own ID, or the name that its items share. */
    String place(long workspaceId, long itemId);

    /** What the tool calls this kind of work, such as "pull request". */
    String noun(long workspaceId, long itemId);

    boolean onItem(long workspaceId, long itemId, String thread);

    Optional<Selected> selected(long workspaceId, long itemId);

    /**
     * Those of these people whose account of the item's tool is linked. A board comes from no tool, so it keeps them
     * all. Nobody for an item that was removed or that the workspace does not hold.
     */
    Set<Long> linked(long workspaceId, long itemId, Set<Long> accounts);

    /** A provider item must have an actor. A local submission returns empty. */
    Optional<Long> acting(long workspaceId, long itemId);

    /** Hold a provider item while the caller decides an objection. A missing actor refuses it. */
    Optional<Long> holdActingConnection(long workspaceId, long itemId);

    boolean holdForAction(Principal owner, long itemId);

    /** As {@link #holdForAction}, for an action that starts now: the owner must still be the acting connection. */
    boolean holdToAct(Principal owner, long itemId);

    Optional<ItemKind> hold(Principal owner, long itemId);
}
