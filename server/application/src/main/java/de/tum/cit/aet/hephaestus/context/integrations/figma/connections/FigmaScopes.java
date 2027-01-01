package de.tum.cit.aet.hephaestus.context.integrations.figma.connections;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import java.util.Map;
import java.util.UUID;

public interface FigmaScopes {
    Map<UUID, String> selected(Receiver receiver);

    record Changed(Receiver receiver) {
        public long workspaceId() {
            return receiver.workspaceId();
        }
    }
}
