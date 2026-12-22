package de.tum.cit.aet.hephaestus.connections.connection;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.api.AuthMode;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * The settings of one connection. Each tool has its own record in its folder, and a {@link ConnectionSettingsType} that
 * names it in the stored row. {@link ConnectionConfigType} stores the address and the provider IDs in columns, and the
 * rest as JSON. A row stays readable only while its record exists, also after the tool is withdrawn.
 */
@NamedInterface(name = "api", propagate = false)
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
public interface ConnectionConfig {
    /** The one kind of connection that can store these settings. */
    IntegrationKind kind();

    /** The address of the server that this connection uses, or null when the tool has only one. */
    default @Nullable String configuredUrl() {
        return null;
    }

    /** The provider's own ID of the one group that the connection follows, or null for a kind without one. */
    default @Nullable Long followedGroupId() {
        return null;
    }

    /** What the stored credential of a connection is for. */
    enum CredentialUse {
        /** A person enters it, and the requests of the workspace use it. */
        PASTED,
        /** The provider gives it, and the requests of the workspace use it. */
        ISSUED,
        /** It only identifies the installation. The requests use another key. */
        IDENTITY,
        /** The connection never stores one. */
        NONE;

        /** Whether a request fails when the stored credential cannot be read. */
        boolean carriesRequests() {
            return this == PASTED || this == ISSUED;
        }

        /** Whether a return from the provider's consent page proves the connection. */
        boolean provedByConsent() {
            return this == ISSUED || this == IDENTITY;
        }
    }

    CredentialUse credentialUse();

    /** How the requests for the work of the workspace sign in, for a tool that holds its source code. */
    default Optional<SourceAccess> sourceAccess() {
        return Optional.empty();
    }

    /**
     * @param installationId the installation that the requests act for, for {@link AuthMode#INSTALLATION_APP}
     */
    record SourceAccess(
            AuthMode mode, String serverUrl, @Nullable Long installationId) {}

    /** Where a person can link their own account, for a tool whose accounts Hephaestus links. */
    default Optional<AccountLink> accountLink(@Nullable String instanceKey) {
        return Optional.empty();
    }

    /** @param teamId the team or workspace at the provider that the account must belong to */
    record AccountLink(
            @Nullable String serverUrl,
            @Nullable String teamId,
            @Nullable String teamName) {}

    /** What the provider said about the stored token, or null when it says nothing. */
    default @Nullable TokenMetadata tokenMetadata() {
        return null;
    }

    /** The last failure of the webhook, or null without one. */
    default @Nullable WebhookFailure webhookFailure() {
        return null;
    }

    /** The settings for a new token on the same connection. What the provider said about the old token goes. */
    default ConnectionConfig withNewToken() {
        return this;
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

    default Optional<PersonSourceNamespace> sourceNamespace(IntegrationKind kind) {
        return PersonSourceNamespace.from(kind.name(), configuredUrl());
    }

    /** The canonical origin of the provider namespace recorded for this connection. */
    default Optional<String> sourceOrigin(IntegrationKind kind) {
        return sourceNamespace(kind).flatMap(namespace -> ScmOrigin.of(namespace.serverUrl()));
    }

    /** The same source and scope with a new credential. */
    default ConnectionConfig reconnected() {
        return this;
    }

    default ConnectionConfig updatedBy(UnaryOperator<ConnectionConfig> mutator) {
        ConnectionConfig next = Objects.requireNonNull(mutator.apply(this), "Connection config");
        if (!next.getClass().equals(getClass()))
            throw new IllegalArgumentException("A config update cannot change the connection mode");
        return next;
    }

    /** Whether Hephaestus registers hooks at this provider for each connection. */
    default boolean holdsHooks() {
        return false;
    }

    /**
     * The settings after the connection adopted a hook. They no longer record a refusal, and they keep a delivery
     * failure only for the same registration.
     */
    default ConnectionConfig withHooksAdopted(boolean sameRegistration) {
        return this;
    }

    /** The settings after the connection dropped its last hook. */
    default ConnectionConfig withoutHooks() {
        return this;
    }

    /** Only the reason crosses the connection boundary. Hook events can contain credentials and private work. */
    enum WebhookFailure {
        CONNECTION_ERROR,
        HTTP_ERROR
    }

    record TokenMetadata(@Nullable LocalDate expiresAt, Instant checkedAt) {}
}
