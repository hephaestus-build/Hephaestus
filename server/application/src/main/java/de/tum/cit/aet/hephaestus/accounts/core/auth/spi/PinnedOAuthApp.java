package de.tum.cit.aet.hephaestus.accounts.core.auth.spi;

import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** The operator fixes an app's endpoints and scopes. The adapter reads only the subject and display hint. */
public interface PinnedOAuthApp {
    record Registration(
            String id, String origin, String scopes, String authorizationUri, String tokenUri, String userInfoUri) {
        public boolean accepts(String registrationId, String baseUrl, String requestedScopes) {
            return !origin.isEmpty()
                    && id.equals(registrationId)
                    && origin.equals(baseUrl)
                    && scopes.equals(requestedScopes);
        }
    }

    record Profile(String id, String confirmation) {
        @Override
        public String toString() {
            return "Linked profile";
        }
    }

    String registrationId();

    Registration registration(@Nullable String consentOrigin);

    Optional<Profile> profile(String accessToken);
}
