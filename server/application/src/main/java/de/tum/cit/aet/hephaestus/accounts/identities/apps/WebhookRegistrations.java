package de.tum.cit.aet.hephaestus.accounts.identities.apps;

import java.util.Optional;
import java.util.UUID;

/** Resolve the signing key from the registration in the address, before trusting a team in the body. */
public interface WebhookRegistrations {
    Optional<Registration> find(UUID appId);

    record Registration(UUID appId, String nativeAppId, String signingSecret) {
        @Override
        public String toString() {
            return "Registration[appId=" + appId + "]";
        }
    }
}
