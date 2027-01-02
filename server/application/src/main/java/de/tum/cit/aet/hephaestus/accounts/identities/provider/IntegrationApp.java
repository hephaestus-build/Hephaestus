package de.tum.cit.aet.hephaestus.accounts.identities.provider;

import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider.ProviderType;
import de.tum.cit.aet.hephaestus.platform.security.SecretBinding;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import jakarta.persistence.CheckConstraint;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.jspecify.annotations.Nullable;

/** The registration that holds the credentials. An instance offer has no server in any customer organization. */
@Entity
@Table(name = "integration_app", check = @CheckConstraint(name = "ck_app_owner", constraint = """
    (organization_id IS NULL AND workspace_id IS NULL AND server_id IS NULL AND type IS NOT NULL AND server_url IS NOT NULL)
    OR (organization_id IS NOT NULL AND server_id IS NOT NULL AND type IS NULL AND server_url IS NULL)
    """))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class IntegrationApp {
    @Id
    private UUID id = UUID.randomUUID();

    @Column(name = "organization_id", updatable = false)
    private @Nullable Long organizationId;

    @Column(name = "workspace_id", updatable = false)
    private @Nullable Long workspaceId;

    @Column(name = "server_id", updatable = false)
    private @Nullable Long serverId;

    @Enumerated(EnumType.STRING)
    @Column(updatable = false, length = 10)
    private @Nullable ProviderType type;

    @Column(name = "server_url", updatable = false, length = 512)
    @Convert(converter = ServerAddress.Storage.class)
    private @Nullable ServerAddress serverUrl;

    @Setter
    @Column(name = "client_id", nullable = false, length = 512)
    private String clientId;

    @Column(name = "client_secret", nullable = false, columnDefinition = "TEXT")
    @Getter(AccessLevel.NONE)
    private String sealedClientSecret;

    @Column(name = "native_app_id", length = 128)
    private @Nullable String nativeAppId;

    @Column(name = "signing_secret", columnDefinition = "TEXT")
    @Getter(AccessLevel.NONE)
    private @Nullable String sealedSigningSecret;

    @Setter
    @Column(nullable = false, length = 512)
    private String scopes;

    @Column(name = "client_secret_set_at", nullable = false)
    private Instant clientSecretSetAt = Instant.now().truncatedTo(ChronoUnit.MICROS);

    @Column(name = "signing_secret_set_at")
    private @Nullable Instant signingSecretSetAt;

    @Column(name = "disabled_at")
    private @Nullable Instant disabledAt;

    void enable(boolean enabled, Instant now) {
        if (enabled) disabledAt = null;
        else if (disabledAt == null) disabledAt = now;
    }

    @Version
    private long version;

    public static IntegrationApp offer(ProviderType type, String serverUrl) {
        var app = new IntegrationApp();
        app.type = type;
        app.serverUrl = ServerAddress.forProvider(type.name(), serverUrl);
        return app;
    }

    public static IntegrationApp onServer(long organizationId, @Nullable Long workspaceId, long serverId) {
        var app = new IntegrationApp();
        app.assign(organizationId, workspaceId, serverId);
        return app;
    }

    void assign(long organization, @Nullable Long workspace, long server) {
        if (organization <= 0 || server <= 0 || (workspace != null && workspace <= 0)) {
            throw new IllegalArgumentException("Invalid app owner or server");
        }
        if (organizationId != null || type != null) throw new IllegalStateException("The app already has an owner");
        organizationId = organization;
        workspaceId = workspace;
        serverId = server;
    }

    /** Caller passes the locally registered server, including its scope. Sign-in has no workspace. */
    public boolean permits(
            long organization,
            @Nullable Long workspace,
            long server,
            @Nullable Long serverWorkspace,
            ProviderType provider,
            String address) {
        if (serverWorkspace != null && !serverWorkspace.equals(workspace)) return false;
        if (type != null)
            return type == provider
                    && ServerAddress.lookup(provider.name(), address)
                            .filter(url -> Objects.equals(url, serverUrl))
                            .isPresent();
        return Objects.equals(organizationId, organization)
                && Objects.equals(serverId, server)
                && (workspaceId == null ? serverWorkspace == null : workspaceId.equals(workspace));
    }

    public String clientSecret(SystemSecrets secrets) {
        return secrets.openText(sealedClientSecret, secretBinding(id));
    }

    public void replaceClientSecret(String value, SystemSecrets secrets) {
        this.sealedClientSecret = secrets.sealText(value, secretBinding(id));
        clientSecretSetAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public void configureSigning(String nativeId, String secret, SystemSecrets secrets) {
        if (nativeId.isBlank() || nativeId.length() > 128 || secret.isBlank()) {
            throw new IllegalArgumentException("Enter the app ID and signing secret.");
        }
        if (nativeAppId != null && !nativeAppId.equals(nativeId)) {
            throw new IllegalArgumentException("Register a new app to use another app ID.");
        }
        sealedSigningSecret = secrets.sealText(secret, signingBinding(id));
        nativeAppId = nativeId;
        signingSecretSetAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public boolean resealWithActiveKey(SystemSecrets secrets) {
        boolean changed = false;
        if (!secrets.isSealedWithActiveKey(sealedClientSecret)) {
            sealedClientSecret = secrets.sealText(clientSecret(secrets), secretBinding(id));
            changed = true;
        }
        String signing = sealedSigningSecret;
        if (signing != null && !secrets.isSealedWithActiveKey(signing)) {
            var binding = signingBinding(id);
            sealedSigningSecret = secrets.sealText(secrets.openText(signing, binding), binding);
            changed = true;
        }
        return changed;
    }

    static SecretBinding signingBinding(UUID id) {
        return SecretBinding.of("integration_app.signing_secret", id.toString());
    }

    static SecretBinding secretBinding(UUID id) {
        return SecretBinding.of("integration_app.client_secret", id.toString());
    }
}
