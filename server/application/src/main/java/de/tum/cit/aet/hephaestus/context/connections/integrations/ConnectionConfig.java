package de.tum.cit.aet.hephaestus.context.connections.integrations;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;

/**
 * The settings of one connection. Each tool has its own record in its folder, and a {@link ConnectionSettingsType} that
 * names it in the stored row. {@code ConnectionConfigType} stores the address and the provider IDs in columns, and the
 * rest as JSON. A row stays readable only while its record exists, also after the tool is withdrawn.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
public interface ConnectionConfig {
    /** The one kind of connection that can store these settings. */
    IntegrationKind kind();

    /** The registration pinned at authorization, if the tool uses OAuth. */
    default @Nullable UUID oauthAppId() {
        return null;
    }

    /** Project only a root that the caller has independently authorized for this connection. */
    default ProviderReference.Place rootPlace(
            ProviderReference.Origin origin, long nativeId, AccountType type, String path) {
        return ProviderReference.UNAVAILABLE;
    }

    /** Return the provider's reported address only if it identifies this installation on this instance. */
    default @Nullable String managementUrl(AccountType type, String path, @Nullable String reported) {
        return null;
    }

    /** The address of the server that this connection uses, or null when the tool has only one. */
    default @Nullable ServerAddress server() {
        return null;
    }

    default @Nullable String configuredUrl() {
        var address = server();
        return address == null ? null : address.value();
    }

    /**
     * The account that this connects, as the provider names it: an installation of the GitHub App, a GitLab group, or a
     * Slack or Outline workspace. Null when the settings name none, as for a GitHub token.
     */
    default @Nullable String providerAccountId() {
        return null;
    }

    /** The account that a new token for this connection must reach, or null when the settings name none. */
    default @Nullable String tokenAccountId() {
        return providerAccountId();
    }

    /** The provider's own ID of the one group that the connection follows, or null for a kind without one. */
    default @Nullable Long connectedGroupId() {
        return null;
    }

    /** What the stored credential of a connection is for. */
    enum CredentialUse {
        /** A person enters it, and the requests of the workspace use it. */
        PASTED,
        /** The provider gives it, and the requests of the workspace use it. */
        ISSUED,
        /** It only identifies the installation. The requests use another key. */
        IDENTITY;

        /** Whether a request fails when the stored credential cannot be read. */
        public boolean carriesRequests() {
            return this == PASTED || this == ISSUED;
        }

        /** Whether a return from the provider's consent page proves the connection. */
        boolean provedByConsent() {
            return this == ISSUED || this == IDENTITY;
        }
    }

    CredentialUse credentialUse();

    /** What this tool may still be asked for while the workspace is not active. */
    default Set<ConnectionPurpose> purposesWhileInactive() {
        return Set.of();
    }

    /** True only when the verified sender and this connection use the same app and installation. */
    default boolean usesInstallation(long appId, String installationId) {
        return false;
    }

    /** How the requests for the work of the workspace sign in, for a tool that holds its source code. */
    default Optional<SourceAccess> sourceAccess() {
        return Optional.empty();
    }

    /**
     * @param installationId the installation that the requests act for, for {@link AuthMode#INSTALLATION_APP}
     */
    record SourceAccess(
            AuthMode mode, ServerAddress server, @Nullable Long installationId) {
        public String serverUrl() {
            return server.value();
        }

        /** Whether the requests go to the server at {@code url}. False when either names no comparable server. */
        public boolean isAt(@Nullable String url) {
            return server.matches(url);
        }

        public boolean allowsClone(@Nullable String cloneUrl) {
            return server.contains(cloneUrl);
        }
    }

    /** Where a person can link their own account, for a tool whose accounts Hephaestus links. */
    default Optional<AccountLink> accountLink() {
        return Optional.empty();
    }

    /** @param teamId the team or workspace at the provider that the account must belong to */
    record AccountLink(
            @Nullable ServerAddress server,
            @Nullable String teamId,
            @Nullable String teamName) {
        public @Nullable String serverUrl() {
            return server == null ? null : server.value();
        }
    }

    /** What the provider said about the stored token, or null when it says nothing. */
    default @Nullable TokenMetadata tokenMetadata() {
        return null;
    }

    /** The same settings with what the provider says now. A tool whose tokens Hephaestus does not look at keeps nothing. */
    default ConnectionConfig withTokenMetadata(@Nullable TokenMetadata metadata) {
        return this;
    }

    /** The settings for a new token on the same connection. What the provider said about the old token goes. */
    default ConnectionConfig withNewToken() {
        return this;
    }

    /**
     * Whether Hephaestus renews the stored token at the provider. That ends the old one for everyone who holds it, so
     * such a token belongs to one connection.
     */
    default boolean renewsToken() {
        return false;
    }

    /** The hosts that a link to this provider may name. A leading dot admits each subdomain. */
    default Set<String> linkHosts() {
        var url = configuredUrl();
        if (url == null || url.isBlank()) return Set.of();
        try {
            var host = URI.create(url.trim()).getHost();
            return host == null ? Set.of() : Set.of(host.toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return Set.of();
        }
    }

    /** Where the people of this source have their identity. A tool with one fixed address gives it here. */
    default Optional<PersonSourceNamespace> sourceNamespace(IntegrationKind kind) {
        if (kind.providerType() == null) return Optional.empty();
        return Optional.ofNullable(server())
                .map(address -> new PersonSourceNamespace(IdentityProviderType.valueOf(kind.name()), address));
    }

    /** A tool can have a server without issuing identities for people. */
    default Optional<ServerAddress> sourceServer(IntegrationKind kind) {
        return kind.providerType() == null
                ? Optional.ofNullable(server())
                : sourceNamespace(kind).map(PersonSourceNamespace::server);
    }

    /** Work links can use a different host from the identity provider. */
    default Optional<String> linkOrigin(IntegrationKind kind) {
        return sourceOrigin(kind);
    }

    /** The canonical origin of the provider namespace recorded for this connection. */
    default Optional<String> sourceOrigin(IntegrationKind kind) {
        return sourceServer(kind).map(ServerAddress::value).flatMap(ScmOrigin::of);
    }

    /**
     * The same source and scope with a new credential.
     *
     * @param confirmed what the check of that credential read
     */
    default ConnectionConfig reconnected(ConnectionConfig confirmed) {
        return this;
    }

    default ConnectionConfig updatedBy(UnaryOperator<ConnectionConfig> mutator) {
        ConnectionConfig next = Objects.requireNonNull(mutator.apply(this), "Connection config");
        if (!next.getClass().equals(getClass()))
            throw new IllegalArgumentException("A config update cannot change the connection mode");
        return next;
    }

    /** Whether Hephaestus registers webhooks at this provider for each connection. */
    default boolean holdsHooks() {
        return false;
    }

    /**
     * What the provider said about the stored token.
     *
     * @param issuedToBot whether the token belongs to a bot user that the provider made only for it, and not to a
     *     person. Null while nobody knows, also in a row that an earlier version stored
     */
    record TokenMetadata(
            @Nullable LocalDate expiresAt,
            Instant checkedAt,
            @Nullable Boolean issuedToBot) {}
}
