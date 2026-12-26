package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.provider.BootstrapOwner;
import java.util.Optional;
import java.util.function.LongSupplier;
import org.springframework.modulith.NamedInterface;

/** The people of a default workspace. The caller holds the copy fence for both ways to write the owner. */
@NamedInterface(name = "spi", propagate = false)
public interface BootstrapPeople {
    /** Looks up a known owner. The returned action checks the same row again under the fence. */
    Optional<LongSupplier> existing(long providerId, String login);

    /** Stores the person that the tool reported. Returns the user id for the owner membership. */
    long store(long providerId, BootstrapOwner owner, String login, String name);

    Optional<Long> admin();
}
