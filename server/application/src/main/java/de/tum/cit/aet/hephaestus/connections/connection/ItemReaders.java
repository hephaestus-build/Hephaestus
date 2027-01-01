package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Authorized;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Find;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Matches;
import org.springframework.modulith.NamedInterface;

/** Supply authenticated IDs. The audience of a shared session is the work's audience, never the sender. */
@NamedInterface(name = "connection", propagate = false)
public interface ItemReaders {
    @NamedInterface(name = "connection", propagate = false)
    enum Purpose { WORK, REVIEW, SHARED, PERSONAL, VIEW, CASE }

    Authorized bind(long workspaceId, long connectionId, long accountId, Purpose purpose);

    Matches find(long workspaceId, String provider, long accountId, Purpose purpose, Find query);
}
