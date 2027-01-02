package de.tum.cit.aet.hephaestus.accounts.identities.spi;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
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
public enum IdentityProviderType implements ProviderReference.Tool, PersonSourceNamespace.Source {
    GITHUB("GitHub", ProviderTeamId.NONE) {
        @Override
        public Optional<String> installationOrigin() {
            return Optional.of("https://github.com");
        }

        @Override
        public boolean submitsReviews() {
            return true;
        }

        @Override
        public boolean showsAllWorkToEachReader() {
            return true;
        }

        @Override
        public boolean numbersIssuesAndChangesTogether() {
            return true;
        }
    },
    GITLAB("GitLab", ProviderTeamId.NONE) {
        @Override
        public Optional<String> sourceOrigin(String serverUrl) {
            return ScmOrigin.serverUrl(serverUrl);
        }
    },
    SLACK("Slack", ProviderTeamId.REQUIRED),
    OUTLINE("Outline", ProviderTeamId.OPTIONAL),
    FIGMA("Figma", ProviderTeamId.NONE),
    OIDC("Single sign-on", ProviderTeamId.NONE);

    /** An optional team key narrows an instance-wide subject to one verified workspace. */
    public enum ProviderTeamId {
        NONE,
        REQUIRED,
        OPTIONAL
    }

    private final ProviderTeamId providerTeamId;

    private final String displayName;

    @Override
    public String displayName() {
        return displayName;
    }

    IdentityProviderType(String displayName, ProviderTeamId providerTeamId) {
        this.displayName = displayName;
        this.providerTeamId = providerTeamId;
    }

    /** The fixed origin of an app installation, when the provider offers this connection flow. */
    public Optional<String> installationOrigin() {
        return Optional.empty();
    }

    /**
     * True where a person submits a review, which keeps its author, its commit and its line comments. False where an
     * approval is one row that changes in place, names no commit, and is used again after the reviewer is erased.
     */
    public boolean submitsReviews() {
        return false;
    }

    /** False where a repository can limit issues, changes and files each to fewer people. */
    public boolean showsAllWorkToEachReader() {
        return false;
    }

    /** True where {@code #4} can also name a pull request. False where issues and changes each count from one. */
    public boolean numbersIssuesAndChangesTogether() {
        return false;
    }

    @Override
    public boolean acceptsSource(String serverUrl) {
        return this != OIDC && sourceOrigin(serverUrl).isPresent();
    }

    /** The server a source can register. A path can identify a separate installation. */
    public Optional<String> sourceOrigin(String serverUrl) {
        return ServerAddress.lookup(name(), serverUrl).map(ServerAddress::value);
    }

    /** An operator must resolve a legacy path before sign-in can use the host root. */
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
