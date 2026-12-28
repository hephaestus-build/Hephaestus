package de.tum.cit.aet.hephaestus.accounts.identity.spi;

import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.Optional;

/**
 * High-level identity provider type.
 *
 * <p>Used to distinguish provider-specific behavior (API clients, sync engines, UI icons)
 * without coupling to the specific authentication mechanism. {@link #GITHUB}/{@link #GITLAB}
 * are SCM providers; {@link #SLACK} is a messaging identity provider (federated login +
 * DM conversation) and {@link #OUTLINE} is a documentation identity provider (link-only OAuth,
 * document authorship attribution) — neither has an SCM sync surface. {@link #OIDC} is an OpenID Connect
 * sign-in issuer: it is no integration, so it has no connection, sync or activity.
 */
public enum IdentityProviderType {
    GITHUB(ProviderTeamId.NONE) {
        @Override
        public boolean keepsSecretTeamsFromMembers() {
            return true;
        }
    },
    GITLAB(ProviderTeamId.NONE) {
        @Override
        public Optional<String> sourceOrigin(String serverUrl) {
            return ScmOrigin.serverUrl(serverUrl);
        }
    },
    SLACK(ProviderTeamId.REQUIRED),
    OUTLINE(ProviderTeamId.OPTIONAL),
    FIGMA(ProviderTeamId.NONE),
    OIDC(ProviderTeamId.NONE);

    /** An optional team key narrows an instance-wide subject to one verified workspace. */
    public enum ProviderTeamId {
        NONE,
        REQUIRED,
        OPTIONAL
    }

    private final ProviderTeamId providerTeamId;

    IdentityProviderType(ProviderTeamId providerTeamId) {
        this.providerTeamId = providerTeamId;
    }

    /** False where a secret team is only a private group, which the members of the workspace may see. */
    public boolean keepsSecretTeamsFromMembers() {
        return false;
    }

    /** The origin a source can register. Retained provider rows can still have legacy paths. */
    public Optional<String> sourceOrigin(String serverUrl) {
        return ScmOrigin.of(serverUrl);
    }

    /** A legacy address on this origin would pass its identity restrictions to a new root provider. */
    public boolean conflictsWithOrigin(String origin, String stored) {
        return sourceOrigin(stored).isEmpty()
                && ScmOrigin.of(stored).filter(origin::equals).isPresent();
    }

    /** Only a known provider can accept a native workspace key on a retained identity. */
    public static ProviderTeamId providerTeamIdFor(String providerType) {
        for (var type : values()) {
            if (type.name().equals(providerType)) return type.providerTeamId;
        }
        return ProviderTeamId.NONE;
    }
}
