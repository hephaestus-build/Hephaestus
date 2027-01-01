package de.tum.cit.aet.hephaestus.accounts.identities.apps;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Credentials for server-side exchanges after the caller has authorized the workspace operation. */
public interface WorkspaceApps {
    /** Recheck a pinned registration without opening its secrets. Withdrawal never changes the pin. */
    boolean available(long workspaceId, UUID appId);

    /** Start authorization with the closest unambiguous registration. */
    Optional<Registration> select(long workspaceId, IntegrationKind kind);

    /** A callback or refresh must use the registration recorded at authorization, even if a closer one now exists. */
    Optional<Registration> find(long workspaceId, IntegrationKind kind, UUID appId);

    /** The selected registration must serve this workspace, tool and exact provider origin. */
    Optional<Long> server(long workspaceId, IntegrationKind kind, UUID appId, String origin);

    record Registration(
            UUID appId,
            String clientId,
            String clientSecret,
            String scopes,
            @Nullable String nativeAppId) {
        @Override
        public String toString() {
            return "Registration[appId=" + appId + "]";
        }
    }
}
