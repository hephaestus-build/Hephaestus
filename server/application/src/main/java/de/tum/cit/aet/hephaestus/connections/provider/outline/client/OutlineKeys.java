package de.tum.cit.aet.hephaestus.connections.provider.outline.client;

import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess.Grant;
import java.util.Optional;

/** The stored keys. No other module gets one: it names the grant, and the client reads the key for the call. */
public interface OutlineKeys {
    /**
     * The key of this grant, decrypted from the row that supplied its address. Empty when the grant is no longer current
     * or its key cannot be read.
     */
    Optional<BearerToken> keyOf(Grant grant);
}
