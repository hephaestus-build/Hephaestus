package de.tum.cit.aet.hephaestus.connections.connection;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.api.AuthMode;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * Sealed per-kind Connection configuration. Persisted as JSONB via Hibernate 7's
 * native {@code @JdbcTypeCode(SqlTypes.JSON)} on {@code Connection.config}; Jackson 3
 * deserialises the discriminator below back into the right record subtype.
 */
@NamedInterface(name = "api", propagate = false)
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
    @JsonSubTypes.Type(value = ConnectionConfig.GitHubAppConfig.class, name = "GITHUB_APP"),
    @JsonSubTypes.Type(value = ConnectionConfig.GitHubPatConfig.class, name = "GITHUB_PAT"),
    @JsonSubTypes.Type(value = ConnectionConfig.GitLabConfig.class, name = "GITLAB"),
    @JsonSubTypes.Type(value = ConnectionConfig.SlackConfig.class, name = "SLACK"),
    @JsonSubTypes.Type(value = ConnectionConfig.OutlineConfig.class, name = "OUTLINE"),
    @JsonSubTypes.Type(value = ConnectionConfig.FigmaConfig.class, name = "FIGMA"),
})
public sealed interface ConnectionConfig
        permits ConnectionConfig.GitHubAppConfig,
                ConnectionConfig.GitHubPatConfig,
                ConnectionConfig.GitLabConfig,
                ConnectionConfig.SlackConfig,
                ConnectionConfig.OutlineConfig,
                ConnectionConfig.FigmaConfig {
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
     * @param installationId    the installation that the requests act for, for {@link AuthMode#INSTALLATION_APP}
     * @param webhookRegistered whether the provider sends events to this connection; null when Hephaestus cannot know
     */
    record SourceAccess(
            AuthMode mode,
            String serverUrl,
            @Nullable Long installationId,
            @Nullable Boolean webhookRegistered) {}

    /** Where a person can link their own account, for a tool whose accounts Hephaestus links. */
    default Optional<AccountLink> accountLink(@Nullable String instanceKey) {
        return Optional.empty();
    }

    /** @param teamId the team or workspace at the provider that the account must belong to */
    record AccountLink(
            @Nullable String serverUrl,
            @Nullable String teamId,
            @Nullable String teamName) {}

    /**
     * The origin that a stored document and the account of its author have in common, for a tool that needs it to match
     * them in SQL. The connection keeps it in a column.
     */
    default @Nullable String accountOrigin() {
        return null;
    }

    /** What the provider said about the stored token, or null when it says nothing. */
    default @Nullable GitLabTokenMetadata tokenMetadata() {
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

    /** Figma has no provider installation or workspace sync streams. */
    record FigmaConfig() implements ConnectionConfig {
        @Override
        public IntegrationKind kind() {
            return IntegrationKind.FIGMA;
        }

        @Override
        public CredentialUse credentialUse() {
            return CredentialUse.NONE;
        }

        @Override
        public Set<String> enabledStreams() {
            return Set.of();
        }
    }

    /** The same source and scope with a new credential. */
    default ConnectionConfig reconnected() {
        return this;
    }

    /** Forgets what was registered at the provider. An activation starts from this, and an ending leaves this. */
    default ConnectionConfig withoutRegistrations() {
        return this;
    }

    default ConnectionConfig updatedBy(UnaryOperator<ConnectionConfig> mutator) {
        ConnectionConfig next = Objects.requireNonNull(mutator.apply(this), "Connection config");
        if (!next.getClass().equals(getClass()))
            throw new IllegalArgumentException("A config update cannot change the connection mode");
        return next;
    }

    /** Enabled sync streams (subset of the source's catalog). */
    Set<String> enabledStreams();

    record GitHubAppConfig(
            @Nullable Long installationId,
            @Nullable Long appId,
            @Nullable String orgLogin,
            @Nullable String serverUrl,
            Set<String> enabledStreams)
            implements ConnectionConfig {
        public GitHubAppConfig(
                @Nullable Long installationId,
                @Nullable String orgLogin,
                @Nullable String serverUrl,
                Set<String> enabledStreams) {
            this(installationId, null, orgLogin, serverUrl, enabledStreams);
        }

        @Override
        public IntegrationKind kind() {
            return IntegrationKind.GITHUB;
        }

        @Override
        public @Nullable String configuredUrl() {
            return serverUrl;
        }

        /** The App signs in with its own key. */
        @Override
        public CredentialUse credentialUse() {
            return CredentialUse.IDENTITY;
        }

        @Override
        public Optional<SourceAccess> sourceAccess() {
            // The provider registers the webhook with the installation.
            return Optional.of(new SourceAccess(
                    AuthMode.INSTALLATION_APP, Objects.requireNonNull(serverUrl), installationId, true));
        }

        public GitHubAppConfig {
            serverUrl = Objects.requireNonNullElse(serverUrl, PersonSourceNamespace.GITHUB_DEFAULT_URL);
        }
    }

    record GitHubPatConfig(
            @Nullable String orgLogin, @Nullable String serverUrl, Set<String> enabledStreams)
            implements ConnectionConfig {
        public GitHubPatConfig {
            serverUrl = Objects.requireNonNullElse(serverUrl, PersonSourceNamespace.GITHUB_DEFAULT_URL);
        }

        @Override
        public IntegrationKind kind() {
            return IntegrationKind.GITHUB;
        }

        @Override
        public @Nullable String configuredUrl() {
            return serverUrl;
        }

        @Override
        public CredentialUse credentialUse() {
            return CredentialUse.PASTED;
        }

        @Override
        public Optional<SourceAccess> sourceAccess() {
            // A person can register a webhook for a token connection, and Hephaestus does not hear of it.
            return Optional.of(
                    new SourceAccess(AuthMode.PERSONAL_ACCESS_TOKEN, Objects.requireNonNull(serverUrl), null, null));
        }
    }

    /**
     * GitLab. The connection's hooks are either one group hook ({@link #gitlabWebhookId}) or, where the GitLab tier has
     * no group hooks, one hook on each monitored project ({@link #projectHooks}). All hooks of one registration share
     * the ownership marker and its hash. {@link #webhooksRefusedAt} records that GitLab refused every hook, until one
     * registers.
     */
    record GitLabConfig(
            String serverUrl,
            Long gitlabGroupId,
            @Nullable Long gitlabWebhookId,
            Set<String> enabledStreams,
            @Nullable GitLabTokenMetadata tokenMetadata,
            GitLabProjectExclusions projectExclusions,
            @Nullable String webhookOwnershipHash,
            @Nullable String webhookOwnershipMarker,
            List<GitLabProjectHook> projectHooks,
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
            projectHooks = List.copyOf(Objects.requireNonNullElse(projectHooks, List.of()));
            if (gitlabWebhookId != null && !projectHooks.isEmpty()) {
                throw new IllegalArgumentException("A GitLab connection has a group hook or project hooks, not both");
            }
        }

        public GitLabConfig(
                String serverUrl,
                Long gitlabGroupId,
                @Nullable Long gitlabWebhookId,
                Set<String> enabledStreams,
                @Nullable GitLabTokenMetadata tokenMetadata,
                GitLabProjectExclusions projectExclusions) {
            this(
                    serverUrl,
                    gitlabGroupId,
                    gitlabWebhookId,
                    enabledStreams,
                    tokenMetadata,
                    projectExclusions,
                    null,
                    null,
                    List.of(),
                    null,
                    null);
        }

        public GitLabConfig(
                String serverUrl,
                Long gitlabGroupId,
                @Nullable Long gitlabWebhookId,
                Set<String> enabledStreams,
                @Nullable GitLabTokenMetadata tokenMetadata) {
            this(
                    serverUrl,
                    gitlabGroupId,
                    gitlabWebhookId,
                    enabledStreams,
                    tokenMetadata,
                    GitLabProjectExclusions.empty());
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
            boolean registered = gitlabWebhookId != null || !projectHooks.isEmpty();
            return Optional.of(new SourceAccess(AuthMode.PERSONAL_ACCESS_TOKEN, serverUrl, null, registered));
        }

        @Override
        public GitLabConfig withoutRegistrations() {
            return withoutWebhooks();
        }

        @Override
        public GitLabConfig withNewToken() {
            return withTokenMetadata(null);
        }

        /** The group hook and its ownership. Adopt it through {@code ProviderResourceRegistrations.completeRegistration}. */
        public GitLabConfig withWebhookOwnership(@Nullable Long id, @Nullable String hash, @Nullable String marker) {
            return new GitLabConfig(
                    serverUrl,
                    gitlabGroupId,
                    id,
                    enabledStreams,
                    tokenMetadata,
                    projectExclusions,
                    hash,
                    marker,
                    List.of(),
                    null,
                    Objects.equals(id, gitlabWebhookId) && Objects.equals(hash, webhookOwnershipHash)
                            ? webhookFailure
                            : null);
        }

        /**
         * Records the hook of project {@code projectId}, registered under {@code marker}. A marker other than the stored
         * one starts a new registration: the hooks of the earlier one are dropped, and the caller has captured their
         * removal.
         */
        public GitLabConfig withProjectHook(long projectId, long hookId, String hash, String marker) {
            var hooks = new ArrayList<GitLabProjectHook>();
            if (marker.equals(webhookOwnershipMarker)) {
                projectHooks.stream()
                        .filter(hook -> hook.projectId() != projectId)
                        .forEach(hooks::add);
            }
            hooks.add(new GitLabProjectHook(projectId, hookId));
            hooks.sort(Comparator.comparingLong(GitLabProjectHook::projectId));
            return new GitLabConfig(
                    serverUrl,
                    gitlabGroupId,
                    null,
                    enabledStreams,
                    tokenMetadata,
                    projectExclusions,
                    hash,
                    marker,
                    hooks,
                    null,
                    marker.equals(webhookOwnershipMarker) ? webhookFailure : null);
        }

        /** Drops the hooks of {@code projectIds}; the caller has captured their removal. */
        public GitLabConfig withoutProjectHooks(Set<Long> projectIds) {
            var hooks = projectHooks.stream()
                    .filter(hook -> !projectIds.contains(hook.projectId()))
                    .toList();
            boolean none = hooks.isEmpty() && gitlabWebhookId == null;
            return new GitLabConfig(
                    serverUrl,
                    gitlabGroupId,
                    gitlabWebhookId,
                    enabledStreams,
                    tokenMetadata,
                    projectExclusions,
                    none ? null : webhookOwnershipHash,
                    none ? null : webhookOwnershipMarker,
                    hooks,
                    webhooksRefusedAt,
                    none ? null : webhookFailure);
        }

        /** Forgets every hook, after their removal was captured or completed. */
        public GitLabConfig withoutWebhooks() {
            return new GitLabConfig(
                    serverUrl,
                    gitlabGroupId,
                    null,
                    enabledStreams,
                    tokenMetadata,
                    projectExclusions,
                    null,
                    null,
                    List.of(),
                    webhooksRefusedAt,
                    null);
        }

        /** Records when GitLab refused every hook, or clears it with {@code null}. */
        public GitLabConfig withWebhooksRefusedAt(@Nullable Instant refusedAt) {
            return new GitLabConfig(
                    serverUrl,
                    gitlabGroupId,
                    gitlabWebhookId,
                    enabledStreams,
                    tokenMetadata,
                    projectExclusions,
                    webhookOwnershipHash,
                    webhookOwnershipMarker,
                    projectHooks,
                    refusedAt,
                    refusedAt == null ? webhookFailure : null);
        }

        public GitLabConfig withWebhookFailure(@Nullable WebhookFailure failure) {
            return new GitLabConfig(
                    serverUrl,
                    gitlabGroupId,
                    gitlabWebhookId,
                    enabledStreams,
                    tokenMetadata,
                    projectExclusions,
                    webhookOwnershipHash,
                    webhookOwnershipMarker,
                    projectHooks,
                    webhooksRefusedAt,
                    failure);
        }

        /** The new token has no health history and must not take over a hook pending removal. */
        @Override
        public GitLabConfig reconnected() {
            return withTokenMetadata(null).withoutWebhooks();
        }

        public GitLabConfig withTokenMetadata(@Nullable GitLabTokenMetadata metadata) {
            return new GitLabConfig(
                    serverUrl,
                    gitlabGroupId,
                    gitlabWebhookId,
                    enabledStreams,
                    metadata,
                    projectExclusions,
                    webhookOwnershipHash,
                    webhookOwnershipMarker,
                    projectHooks,
                    webhooksRefusedAt,
                    webhookFailure);
        }

        public GitLabConfig withProjectExclusions(GitLabProjectExclusions exclusions) {
            return new GitLabConfig(
                    serverUrl,
                    gitlabGroupId,
                    gitlabWebhookId,
                    enabledStreams,
                    tokenMetadata,
                    exclusions,
                    webhookOwnershipHash,
                    webhookOwnershipMarker,
                    projectHooks,
                    webhooksRefusedAt,
                    webhookFailure);
        }

        /**
         * Returns a copy with {@link #gitlabWebhookId} replaced, stamped after webhook
         * registration/adoption. Adopt the result through {@code ProviderResourceRegistrations.completeRegistration}, which checks its lifecycle.
         */
        public GitLabConfig withGitlabWebhookId(@Nullable Long webhookId) {
            return new GitLabConfig(
                    serverUrl,
                    gitlabGroupId,
                    webhookId,
                    enabledStreams,
                    tokenMetadata,
                    projectExclusions,
                    Objects.equals(webhookId, gitlabWebhookId) ? webhookOwnershipHash : null,
                    Objects.equals(webhookId, gitlabWebhookId) ? webhookOwnershipMarker : null,
                    webhookId == null ? projectHooks : List.of(),
                    webhookId == null ? webhooksRefusedAt : null,
                    Objects.equals(webhookId, gitlabWebhookId) ? webhookFailure : null);
        }

        /** Returns a copy with the provider-verified group ID. */
        public GitLabConfig withGitlabGroupId(Long groupId) {
            return new GitLabConfig(
                    serverUrl,
                    groupId,
                    gitlabWebhookId,
                    enabledStreams,
                    tokenMetadata,
                    projectExclusions,
                    webhookOwnershipHash,
                    webhookOwnershipMarker,
                    projectHooks,
                    webhooksRefusedAt,
                    webhookFailure);
        }
    }

    /** Only the reason crosses the connection boundary. Hook events can contain credentials and private work. */
    enum WebhookFailure {
        CONNECTION_ERROR,
        HTTP_ERROR
    }

    /** The hook that Hephaestus registered on one GitLab project, by GitLab's project and hook ids. */
    record GitLabProjectHook(long projectId, long hookId) {
        public GitLabProjectHook {
            if (projectId <= 0 || hookId <= 0) throw new IllegalArgumentException("A project hook has GitLab ids");
        }
    }

    /**
     * Explicit stops identify projects by the provider ID and survive mirror deletion.
     * A fresh Stop replaces its receipt, and Add clears it. Removal of retained work must name that receipt,
     * so a request prepared for an earlier Stop cannot remove the work of a later one.
     * A stop recorded before receipts existed needs another Stop before its retained work can be removed.
     */
    record GitLabProjectExclusions(Set<Long> nativeIds, Map<Long, UUID> stopReceipts) {
        public GitLabProjectExclusions {
            nativeIds = Set.copyOf(Objects.requireNonNullElse(nativeIds, Set.of()));
            stopReceipts = Map.copyOf(Objects.requireNonNullElse(stopReceipts, Map.of()));
            if (nativeIds.stream().anyMatch(id -> id <= 0)) {
                throw new IllegalArgumentException("Project stops require positive provider IDs");
            }
            if (!nativeIds.containsAll(stopReceipts.keySet())) {
                throw new IllegalArgumentException("A stop receipt requires the excluded project ID");
            }
        }

        public static GitLabProjectExclusions empty() {
            return new GitLabProjectExclusions(Set.of(), Map.of());
        }

        public boolean excludes(long nativeId) {
            return nativeIds.contains(nativeId);
        }

        public Optional<UUID> stopReceipt(long nativeId) {
            return Optional.ofNullable(stopReceipts.get(nativeId));
        }

        /** A fresh Stop replaces the receipt, so an older Remove cannot release the newer Stop's work. */
        public GitLabProjectExclusions stop(long nativeId, UUID receipt) {
            Set<Long> ids = new HashSet<>(nativeIds);
            ids.add(nativeId);
            Map<Long, UUID> receipts = new HashMap<>(stopReceipts);
            receipts.put(nativeId, receipt);
            return new GitLabProjectExclusions(ids, receipts);
        }

        /** Keeps the project excluded with its receipt spent, as it is once the retained work is removed. */
        public GitLabProjectExclusions stopWithoutReceipt(long nativeId) {
            Set<Long> ids = new HashSet<>(nativeIds);
            ids.add(nativeId);
            Map<Long, UUID> receipts = new HashMap<>(stopReceipts);
            receipts.remove(nativeId);
            return new GitLabProjectExclusions(ids, receipts);
        }

        public GitLabProjectExclusions include(long nativeId) {
            Set<Long> ids = new HashSet<>(nativeIds);
            ids.remove(nativeId);
            Map<Long, UUID> receipts = new HashMap<>(stopReceipts);
            receipts.remove(nativeId);
            return new GitLabProjectExclusions(ids, receipts);
        }
    }

    record GitLabTokenMetadata(@Nullable LocalDate expiresAt, Instant checkedAt) {}

    /** Slack bot identity, enabled streams, and message-retention configuration. */
    record SlackConfig(
            @Nullable String teamId,
            @Nullable String botUserId,
            @Nullable String botTokenFingerprint,
            @Nullable String teamName,
            @Nullable Integer retentionDays,
            Set<String> enabledStreams)
            implements ConnectionConfig {
        public SlackConfig(
                @Nullable String teamId,
                @Nullable String teamName,
                @Nullable Integer retentionDays,
                Set<String> enabledStreams) {
            this(teamId, null, null, teamName, retentionDays, enabledStreams);
        }

        /** Default bounded-retention window for ingested Slack messages, in days. */
        public static final int DEFAULT_RETENTION_DAYS = 30;

        @Override
        public IntegrationKind kind() {
            return IntegrationKind.SLACK;
        }

        @Override
        public CredentialUse credentialUse() {
            return CredentialUse.ISSUED;
        }

        @Override
        public Optional<AccountLink> accountLink(@Nullable String instanceKey) {
            return Optional.of(new AccountLink("https://slack.com", teamId, teamName));
        }

        /** Slack gives each team a subdomain. */
        @Override
        public Set<String> linkHosts() {
            return Set.of("slack.com", ".slack.com");
        }

        /** The configured retention window, or {@link #DEFAULT_RETENTION_DAYS} when unset. */
        public int retentionDaysOrDefault() {
            return retentionDays != null ? retentionDays : DEFAULT_RETENTION_DAYS;
        }
    }

    /**
     * Outline — the server host and (when the change-notification subscription is registered)
     * its id plus the route it posts to ({@code keyId/routeId}, from which the receiver derives its signing secret). Which collections are mirrored is NOT config: the
     * {@code outline_collection} registry is the single source of truth, populated post-connect
     * through the admin surface.
     *
     * <p>{@code serverUrl} is validated against the SSRF guard before any request is made.
     * The webhook fields stay {@code null} until a change-notification subscription is registered.
     */
    record OutlineConfig(
            @Nullable String serverUrl,
            @Nullable String webhookSubscriptionId,
            @Nullable String webhookRoute,
            Set<String> enabledStreams)
            implements ConnectionConfig {
        @Override
        public IntegrationKind kind() {
            return IntegrationKind.OUTLINE;
        }

        @Override
        public @Nullable String configuredUrl() {
            return serverUrl;
        }

        @Override
        public CredentialUse credentialUse() {
            return CredentialUse.PASTED;
        }

        @Override
        public Optional<AccountLink> accountLink(@Nullable String instanceKey) {
            return Optional.of(new AccountLink(serverUrl, instanceKey, null));
        }

        @Override
        public @Nullable String accountOrigin() {
            return ScmOrigin.of(serverUrl).orElse(null);
        }

        /**
         * Returns a copy with the change-notification subscription id and route
         * replaced, stamped after the subscription is registered. Adopt the result through {@code ProviderResourceRegistrations.completeRegistration}, which checks its lifecycle.
         */
        public OutlineConfig withWebhookSubscription(@Nullable String subscriptionId, @Nullable String route) {
            return new OutlineConfig(serverUrl, subscriptionId, route, enabledStreams);
        }

        @Override
        public OutlineConfig withoutRegistrations() {
            return withWebhookSubscription(null, null);
        }
    }
}
