package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Authorized;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Find;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Matches;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.springframework.modulith.NamedInterface;

/** Supply authenticated IDs. The audience of a shared session is the work's audience, never the sender. */
@NamedInterface(name = "connection", propagate = false)
public interface ItemReaders {
    @NamedInterface(name = "connection", propagate = false)
    enum Purpose {
        WORK,
        REVIEW,
        SHARED,
        PERSONAL,
        VIEW,
        CASE
    }

    /** Installed readers, also for stored work whose connection is paused. This grants no live access. */
    Map<String, Integration.Read<?, ?, ?>> installed();

    /** The provider of each usable connection. A declaration gives no access to the data. */
    Map<Long, String> active(long workspaceId);

    /**
     * The provider of each connection that owns the address and whose tool gives no answer until a problem ends. It reads
     * no stored work, so it says nothing about the work at the address.
     */
    Map<Long, String> away(long workspaceId, URI address);

    Authorized bind(long workspaceId, long connectionId, long accountId, Purpose purpose);

    /**
     * The stored work that a link names, for each usable connection that has it. The read belongs to no person, with
     * {@link Purpose#WORK}. It reads the workspace and its connections once for all connections, because the match
     * reads stored rows only and ends at once. The answer names the item and gives none of its content.
     */
    Map<Long, Address> matches(long workspaceId, URI link);

    /** Bind a personal query without requiring it to name a starting item. */
    Authorized personal(long workspaceId, long accountId);

    @NamedInterface(name = "connection", propagate = false)
    record Destination(Authorized reader, Address address) {}

    /** The caller authenticates the Review and supplies the selected item's pinned revision. */
    Destination review(long workspaceId, long connectionId, String kind, String item, String revision);

    /** A shared session starts at the selected item's declared destination. */
    Destination shared(long workspaceId, long connectionId, String kind, String item);

    /** The verified event supplies the destination. Reuse this binding to check the reply before delivery. */
    Authorized shared(long workspaceId, long connectionId, Address destination);

    /** Same audience on other active connections. Credentials and subjects are resolved independently. */
    List<Authorized> linked(Authorized source);

    Matches find(long workspaceId, String provider, long accountId, Purpose purpose, Find query);
}
