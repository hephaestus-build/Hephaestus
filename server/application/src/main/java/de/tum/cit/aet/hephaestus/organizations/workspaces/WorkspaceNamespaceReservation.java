package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.platform.security.KeyedHash;
import de.tum.cit.aet.hephaestus.platform.security.StoredSystemSecrets;
import org.springframework.stereotype.Component;

/** What an erased personal namespace keeps instead of its slug, so nobody can take the slug while it is not stored. */
@Component
public class WorkspaceNamespaceReservation {

    /** The name of the HMAC key in {@code system_secret}. The 1.0 migration stores the key that 0.x derived. */
    public static final String KEY_NAME = "namespace-reservation";

    private final StoredSystemSecrets storedSecrets;

    public WorkspaceNamespaceReservation(StoredSystemSecrets storedSecrets) {
        this.storedSecrets = storedSecrets;
    }

    /** The token that keeps an erased slug reserved. */
    public String slugToken(String slug) {
        return KeyedHash.of(storedSecrets, KEY_NAME, "slug\0" + slug);
    }
}
