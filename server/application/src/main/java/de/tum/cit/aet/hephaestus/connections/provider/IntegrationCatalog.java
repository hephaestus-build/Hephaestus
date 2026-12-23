package de.tum.cit.aet.hephaestus.connections.provider;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.Set;
import org.springframework.modulith.NamedInterface;

/** The name that a message to a person gives a provider. */
@FunctionalInterface
@NamedInterface(name = "spi", propagate = false)
public interface IntegrationCatalog {
    String displayName(IntegrationKind kind);

    interface Registered extends IntegrationCatalog {
        /**
         * The kinds that a workspace can connect in this build. A kind that is only turned off on this instance is one of
         * them. Of the others, a connection can still be stored, and it needs no adapter to end.
         */
        Set<IntegrationKind> connectableKinds();

        /** The kinds that this instance turns on. */
        Set<IntegrationKind> enabledKinds();
    }
}
