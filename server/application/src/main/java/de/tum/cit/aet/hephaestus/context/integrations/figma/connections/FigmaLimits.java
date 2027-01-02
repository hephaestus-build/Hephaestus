package de.tum.cit.aet.hephaestus.context.integrations.figma.connections;

import de.tum.cit.aet.hephaestus.context.connections.contract.RateLimitSnapshot;
import java.util.Optional;

public interface FigmaLimits {
    /** The last known wait for this Figma account, without a provider call. */
    Optional<RateLimitSnapshot> limitOf(String account);
}
