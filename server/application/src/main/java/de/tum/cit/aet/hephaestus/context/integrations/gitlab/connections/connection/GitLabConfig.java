package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * GitLab. The connection's webhooks are rows ({@code ConnectionWebhooks}), and what GitLab says about them is a problem of
 * the connection ({@code Connection#hasReported}).
 */
public record GitLabConfig(
        @JsonProperty("serverUrl") ServerAddress server,
        Long gitlabGroupId,
        @Nullable TokenMetadata tokenMetadata) implements ConnectionConfig {
    public GitLabConfig(String serverUrl, Long gitlabGroupId, @Nullable TokenMetadata tokenMetadata) {
        this(ServerAddress.of(serverUrl), gitlabGroupId, tokenMetadata);
    }

    public String serverUrl() {
        return server.value();
    }

    public GitLabConfig {
        if (gitlabGroupId == null || gitlabGroupId <= 0) {
            throw new InvalidInputException(
                    "A GitLab connection requires the provider group ID. Verify the group before connecting.");
        }
        if (ScmOrigin.serverUrl(server.value()).isEmpty())
            throw new IllegalArgumentException("A GitLab connection requires a server URL without a path.");
    }

    @Override
    public ProviderReference.Place rootPlace(
            ProviderReference.Origin origin, long nativeId, AccountType type, String path) {
        if (type != AccountType.ORG || gitlabGroupId != nativeId || path.isBlank())
            return ProviderReference.UNAVAILABLE;
        return new ProviderReference.VisiblePlace(
                "AVAILABLE",
                Long.toString(nativeId),
                "scm.group",
                origin,
                new ProviderReference.Noun("group", "groups"),
                null,
                path.substring(path.lastIndexOf('/') + 1),
                path,
                null,
                null,
                null,
                null);
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public @Nullable String providerAccountId() {
        return String.valueOf(connectedGroupId());
    }

    @Override
    public String configuredUrl() {
        return server.value();
    }

    @Override
    public Long connectedGroupId() {
        return gitlabGroupId;
    }

    @Override
    public CredentialUse credentialUse() {
        return CredentialUse.PASTED;
    }

    /** Only the read that settles a write which already left. */
    @Override
    public Set<ConnectionPurpose> purposesWhileInactive() {
        return Set.of(ConnectionPurpose.STARTED_WRITE);
    }

    @Override
    public Optional<SourceAccess> sourceAccess() {
        return Optional.of(new SourceAccess(AuthMode.ACCESS_TOKEN, server, null));
    }

    @Override
    public GitLabConfig withNewToken() {
        return withTokenMetadata(null);
    }

    @Override
    public boolean renewsToken() {
        return true;
    }

    @Override
    public boolean holdsHooks() {
        return true;
    }

    /** The new token has no health history and must not take over a webhook pending removal. */
    @Override
    public GitLabConfig reconnected(ConnectionConfig confirmed) {
        return withTokenMetadata(null);
    }

    @Override
    public GitLabConfig withTokenMetadata(@Nullable TokenMetadata metadata) {
        return new GitLabConfig(server, gitlabGroupId, metadata);
    }

    /** Returns a copy with the provider-verified group ID. */
    public GitLabConfig withGitlabGroupId(Long groupId) {
        return new GitLabConfig(server, groupId, tokenMetadata);
    }
}
