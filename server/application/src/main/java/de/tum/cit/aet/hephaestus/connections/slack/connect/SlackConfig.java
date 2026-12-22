package de.tum.cit.aet.hephaestus.connections.slack.connect;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.AccountLink;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.CredentialUse;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** Slack bot identity and message-retention configuration. */
@NamedInterface(name = "api", propagate = false)
public record SlackConfig(
        @Nullable String teamId,
        @Nullable String botUserId,
        @Nullable String botTokenFingerprint,
        @Nullable String teamName,
        @Nullable Integer retentionDays)
        implements ConnectionConfig {
    public SlackConfig(@Nullable String teamId, @Nullable String teamName, @Nullable Integer retentionDays) {
        this(teamId, null, null, teamName, retentionDays);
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
