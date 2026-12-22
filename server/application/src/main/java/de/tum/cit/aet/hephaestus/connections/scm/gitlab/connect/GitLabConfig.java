package de.tum.cit.aet.hephaestus.connections.scm.gitlab.connect;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.AuthMode;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.CredentialUse;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.TokenMetadata;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.WebhookFailure;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * GitLab. The connection's hooks are rows ({@code ConnectionHooks}). {@link #webhooksRefusedAt} records that GitLab
 * refused every hook, until one registers.
 */
@NamedInterface(name = "api", propagate = false)
public record GitLabConfig(
        String serverUrl,
        Long gitlabGroupId,
        @Nullable TokenMetadata tokenMetadata,
        GitLabProjectExclusions projectExclusions,
        @Nullable Instant webhooksRefusedAt,
        @Nullable WebhookFailure webhookFailure)
        implements ConnectionConfig {
    public GitLabConfig {
        if (gitlabGroupId == null || gitlabGroupId <= 0) {
            throw new InvalidInputException(
                    "A GitLab connection requires the provider group ID. Verify the group before connecting.");
        }
        Objects.requireNonNull(serverUrl, "A GitLab connection names its server");
        if (ScmOrigin.serverUrl(serverUrl).isEmpty())
            throw new IllegalArgumentException("A GitLab connection requires a server URL without a path.");
        projectExclusions = Objects.requireNonNullElseGet(projectExclusions, GitLabProjectExclusions::empty);
    }

    public GitLabConfig(
            String serverUrl,
            Long gitlabGroupId,
            @Nullable TokenMetadata tokenMetadata,
            GitLabProjectExclusions projectExclusions) {
        this(serverUrl, gitlabGroupId, tokenMetadata, projectExclusions, null, null);
    }

    public GitLabConfig(String serverUrl, Long gitlabGroupId, @Nullable TokenMetadata tokenMetadata) {
        this(serverUrl, gitlabGroupId, tokenMetadata, GitLabProjectExclusions.empty());
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public String configuredUrl() {
        return serverUrl;
    }

    @Override
    public Long followedGroupId() {
        return gitlabGroupId;
    }

    @Override
    public CredentialUse credentialUse() {
        return CredentialUse.PASTED;
    }

    @Override
    public Optional<SourceAccess> sourceAccess() {
        return Optional.of(new SourceAccess(AuthMode.PERSONAL_ACCESS_TOKEN, serverUrl, null));
    }

    @Override
    public GitLabConfig withNewToken() {
        return withTokenMetadata(null);
    }

    @Override
    public boolean holdsHooks() {
        return true;
    }

    @Override
    public GitLabConfig withHooksAdopted(boolean sameRegistration) {
        return new GitLabConfig(
                serverUrl,
                gitlabGroupId,
                tokenMetadata,
                projectExclusions,
                null,
                sameRegistration ? webhookFailure : null);
    }

    @Override
    public GitLabConfig withoutHooks() {
        return withWebhookFailure(null);
    }

    /** Records when GitLab refused every hook, or clears it with {@code null}. */
    public GitLabConfig withWebhooksRefusedAt(@Nullable Instant refusedAt) {
        return new GitLabConfig(
                serverUrl,
                gitlabGroupId,
                tokenMetadata,
                projectExclusions,
                refusedAt,
                refusedAt == null ? webhookFailure : null);
    }

    public GitLabConfig withWebhookFailure(@Nullable WebhookFailure failure) {
        return new GitLabConfig(serverUrl, gitlabGroupId, tokenMetadata, projectExclusions, webhooksRefusedAt, failure);
    }

    /** The new token has no health history and must not take over a hook pending removal. */
    @Override
    public GitLabConfig reconnected() {
        return withTokenMetadata(null);
    }

    public GitLabConfig withTokenMetadata(@Nullable TokenMetadata metadata) {
        return new GitLabConfig(
                serverUrl, gitlabGroupId, metadata, projectExclusions, webhooksRefusedAt, webhookFailure);
    }

    public GitLabConfig withProjectExclusions(GitLabProjectExclusions exclusions) {
        return new GitLabConfig(serverUrl, gitlabGroupId, tokenMetadata, exclusions, webhooksRefusedAt, webhookFailure);
    }

    /** Returns a copy with the provider-verified group ID. */
    public GitLabConfig withGitlabGroupId(Long groupId) {
        return new GitLabConfig(
                serverUrl, groupId, tokenMetadata, projectExclusions, webhooksRefusedAt, webhookFailure);
    }
}
