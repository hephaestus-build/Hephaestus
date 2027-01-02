package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

/** Why Hephaestus may change something at a provider, or why it may not. */
@Schema(name = "ProviderChangesState")
public enum ProviderChangesState {
    /** The database belongs to the configured public address. */
    ALLOWED,
    /** The database belongs to another public address. */
    ADDRESS_CHANGED,
    /**
     * No address is stored, so the server cannot tell which one the database belongs to. A webhook check decides it when
     * a provider still has a recorded webhook, else an instance admin does.
     */
    ADDRESS_UNKNOWN,
    /** An instance admin or a database restore holds changes, whatever address is stored. */
    HELD;

    static ProviderChangesState of(boolean held, @Nullable String storedAddress, PublicApiUrls urls) {
        if (held) return HELD;
        if (storedAddress == null) return ADDRESS_UNKNOWN;
        // The one stored address is that of the installation. Every organization on its own host belongs to it.
        return ScmOrigin.of(storedAddress)
                        .filter(urls.installationOrigin()::equals)
                        .isPresent()
                ? ALLOWED
                : ADDRESS_CHANGED;
    }
}
