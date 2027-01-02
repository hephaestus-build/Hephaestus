package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Performed;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import java.util.Objects;
import org.springframework.modulith.NamedInterface;

/** Keep the original kind, target and marker even when there is no remote location yet. */
@NamedInterface(name = "integrations", propagate = false)
public record UnconfirmedAction<T extends ActionHandler.Destination>(
        Principal owner, String kind, String deliveryId, String marker, T target) {
    @NamedInterface(name = "integrations", propagate = false)
    public sealed interface Resolution {
        @NamedInterface(name = "integrations", propagate = false)
        record Confirmed(Performed result) implements Resolution {}

        @NamedInterface(name = "integrations", propagate = false)
        enum Unresolved implements Resolution {
            ADMINISTRATOR,
            UNKNOWN
        }

        @NamedInterface(name = "integrations", propagate = false)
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
