package de.tum.cit.aet.hephaestus.core.auth.spi;

import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** The instance app reads the subject once during the OAuth callback. */
public interface FigmaIdentity {
    record Profile(String id, @Nullable String handle) {}

    String apiOrigin();

    String requireConsentOrigin(String origin);

    Optional<Profile> profile(String accessToken);
}
