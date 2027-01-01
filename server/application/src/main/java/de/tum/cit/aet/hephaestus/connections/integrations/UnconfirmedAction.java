package de.tum.cit.aet.hephaestus.connections.integrations;

import de.tum.cit.aet.hephaestus.connections.integrations.ActionHandler.Performed;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Principal;
import java.util.Objects;

/** Keep the original kind, target and marker even when there is no remote location yet. */
@org.springframework.modulith.NamedInterface(name = "integrations", propagate = false)
public record UnconfirmedAction<T>(Principal owner, String kind, String deliveryId, String marker, T target) {
    public sealed interface Resolution {
        record Confirmed(Performed result) implements Resolution {}

        enum Unresolved implements Resolution {
            ADMINISTRATOR,
            UNKNOWN
        }

        enum Absent implements Resolution {
            NO_COPY
        }
    }

    public UnconfirmedAction {
        Objects.requireNonNull(owner);
        if (kind.isBlank() || deliveryId.isBlank() || marker.isBlank())
            throw new IllegalArgumentException("Missing action identity");
        Objects.requireNonNull(target);
    }
}
