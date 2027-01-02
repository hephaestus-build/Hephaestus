package de.tum.cit.aet.hephaestus.context.integrations.slack.connections;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Slack bot identity and message-retention configuration. */
public record SlackConfig(
        @Nullable String teamId,
        @Nullable String botUserId,
        @Nullable String botTokenFingerprint,
        @Nullable String teamName,
        @Nullable Integer retentionDays,
        @Nullable String teamUrl,
        @Nullable UUID oauthAppId)
        implements ConnectionConfig {
    public SlackConfig {
        if (teamUrl != null && !teamUrl.matches("https://[a-z0-9][a-z0-9-]{0,62}\\.slack\\.com/")) teamUrl = null;
    }

    public SlackConfig(
            @Nullable String teamId,
            @Nullable String botUserId,
            @Nullable String botTokenFingerprint,
            @Nullable String teamName,
            @Nullable Integer retentionDays,
            @Nullable String teamUrl) {
        this(teamId, botUserId, botTokenFingerprint, teamName, retentionDays, teamUrl, null);
    }

    public SlackConfig(
            @Nullable String teamId,
            @Nullable String botUserId,
            @Nullable String botTokenFingerprint,
            @Nullable String teamName,
            @Nullable Integer retentionDays) {
        this(teamId, botUserId, botTokenFingerprint, teamName, retentionDays, null);
    }

    public SlackConfig(@Nullable String teamId, @Nullable String teamName, @Nullable Integer retentionDays) {
        this(teamId, null, null, teamName, retentionDays);
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    @Override
    public @Nullable String providerAccountId() {
        return teamId;
    }

    @Override
    public CredentialUse credentialUse() {
        return CredentialUse.ISSUED;
    }

    /** What a person is owed, what a restore must know, and whether Slack still accepts the token. */
    @Override
    public Set<ConnectionPurpose> purposesWhileInactive() {
        return EnumSet.of(
                ConnectionPurpose.PERSON_ERASURE,
                ConnectionPurpose.CONSENT_WITHDRAWAL,
                ConnectionPurpose.RESTORE_READBACK,
                ConnectionPurpose.CREDENTIAL_CHECK);
    }

    @Override
    public Optional<AccountLink> accountLink() {
        return Optional.of(new AccountLink(ServerAddress.of("https://slack.com"), teamId, teamName));
    }

    @Override
    public Optional<PersonSourceNamespace> sourceNamespace(IntegrationKind kind) {
        return Optional.of(
                new PersonSourceNamespace(IdentityProviderType.valueOf(kind.name()), PersonSourceNamespace.SLACK_URL));
    }

    @Override
    public Optional<String> linkOrigin(IntegrationKind kind) {
        return teamUrl == null ? sourceOrigin(kind) : Optional.of(teamUrl);
    }

    /** Slack gives each team a subdomain. */
    @Override
    public Set<String> linkHosts() {
        return Set.of("slack.com", ".slack.com");
    }
}
