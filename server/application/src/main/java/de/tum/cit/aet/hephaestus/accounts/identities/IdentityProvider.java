package de.tum.cit.aet.hephaestus.accounts.identities;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationOwned;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.annotations.CreationTimestamp;
import org.jspecify.annotations.Nullable;

/** One server in an organization or one of its workspaces. Only the ID identifies it. */
@Entity
@Table(name = "integration_server")
@Getter
@Setter
@NoArgsConstructor
@ToString
public class IdentityProvider extends OrganizationOwned {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Nullable
    private Long id;

    @Column(name = "workspace_id", updatable = false)
    private @Nullable Long workspaceId;

    @Column(name = "installation_app_id")
    private @Nullable UUID installationAppId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private IdentityProviderType type;

    @Column(name = "server_url", updatable = false, nullable = false, length = 512)
    @Setter(AccessLevel.NONE)
    @Convert(converter = ServerAddress.Storage.class)
    private ServerAddress serverUrl;

    public String getServerUrl() {
        return serverUrl.value();
    }

    @Nullable
    @Column(name = "outline_origin", length = 512)
    private String outlineOrigin;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    @Nullable
    private Instant createdAt;

    public IdentityProvider(IdentityProviderType type, String serverUrl) {
        this.type = type;
        this.serverUrl = ServerAddress.forProvider(type.name(), serverUrl);
    }

    @PrePersist
    @PreUpdate
    public void storeOutlineOrigin() {
        outlineOrigin = outlineOrigin(type.name(), serverUrl.value());
    }

    public static @Nullable String outlineOrigin(String providerType, String serverUrl) {
        return "OUTLINE".equals(providerType) ? ScmOrigin.of(serverUrl).orElse(null) : null;
    }

    // Proxy-aware, like BaseGitServiceEntity#equals.
    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof IdentityProvider that)) return false;
        return id != null && id.equals(that.getId());
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
