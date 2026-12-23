package de.tum.cit.aet.hephaestus.accounts.identity.spi;

import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * High-level identity provider type.
 *
 * <p>Used to distinguish provider-specific behavior (API clients, sync engines, UI icons)
 * without coupling to the specific authentication mechanism. {@link #GITHUB}/{@link #GITLAB}
 * are SCM providers; {@link #SLACK} is a messaging identity provider (federated login +
 * DM conversation) and {@link #OUTLINE} is a documentation identity provider (link-only OAuth,
 * document authorship attribution) — neither has an SCM sync surface. {@link #OIDC} is an OpenID Connect
 * sign-in issuer: it is no integration, so it has no {@link IntegrationKind}, connection, sync or activity.
 */
public enum IdentityProviderType {
    GITHUB(IntegrationKind.GITHUB, true, ProviderTeamId.NONE),
    GITLAB(IntegrationKind.GITLAB, true, ProviderTeamId.NONE) {
        @Override
        public Optional<String> sourceOrigin(String serverUrl) {
            return ScmOrigin.serverUrl(serverUrl);
        }
    },
    SLACK(IntegrationKind.SLACK, false, ProviderTeamId.REQUIRED),
    OUTLINE(IntegrationKind.OUTLINE, false, ProviderTeamId.OPTIONAL),
    FIGMA(IntegrationKind.FIGMA, false, ProviderTeamId.NONE),
    OIDC(null, false, ProviderTeamId.NONE);

    /** An optional team key narrows an instance-wide subject to one verified workspace. */
    public enum ProviderTeamId {
        NONE,
        REQUIRED,
        OPTIONAL
    }

    private final @Nullable IntegrationKind kind;
    private final boolean scm;
    private final ProviderTeamId providerTeamId;

    IdentityProviderType(@Nullable IntegrationKind kind, boolean scm, ProviderTeamId providerTeamId) {
        this.kind = kind;
        this.scm = scm;
        this.providerTeamId = providerTeamId;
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

    /**
     * Narrow an {@link IntegrationKind} to the SCM-only subset of the provider registry.
     *
     * @throws IllegalArgumentException if {@code kind} is not an SCM kind
     */
    public static IdentityProviderType from(IntegrationKind kind) {
        for (IdentityProviderType type : values()) {
            if (type.kind == kind && type.scm) {
                return type;
            }
        }
        throw new IllegalArgumentException(
                "IntegrationKind " + kind + " is not an SCM kind and has no IdentityProviderType");
    }

    /** The integration this provider is served by; the SPI vocabulary agent code dispatches on. Null for OIDC. */
    public @Nullable IntegrationKind kind() {
        return kind;
    }
}
