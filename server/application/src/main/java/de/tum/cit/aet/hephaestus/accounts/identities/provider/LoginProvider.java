package de.tum.cit.aet.hephaestus.accounts.identities.provider;

import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationOwned;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** A sign-in method has one server in its own organization. */
@Entity
@Table(
        name = "login_provider",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uq_login_provider_registration",
                    columnNames = {"organization_id", "registration_id"}),
            @UniqueConstraint(
                    name = "uq_login_provider_server",
                    columnNames = {"organization_id", "server_id"})
        })
@Getter
@Setter
@NoArgsConstructor
public class LoginProvider extends OrganizationOwned {

    @NamedInterface("login-providers")
    public enum ProviderType {
        GITHUB(Link.STANDARD, false, true),
        /** Its user endpoint reports when the primary address was confirmed. */
        GITLAB(Link.STANDARD, true, true),
        /** Link-only OIDC provider; attaching its identity requires an authenticated account. */
        SLACK(Link.TEAM),
        /** Link-only OAuth2 provider; Outline identity comes from POST /api/auth.info, without OIDC discovery. */
        OUTLINE(Link.TEAM),
        /** A generic OpenID Connect issuer; {@code base_url} holds the issuer. It signs in. */
        OIDC,
        FIGMA(Link.DIRECT);

        private enum Link {
            STANDARD,
            TEAM,
            DIRECT
        }

        private final Link link;
        private final boolean datesEmailConfirmation;
        private final boolean datesAccountCreation;

        ProviderType() {
            this(Link.STANDARD);
        }

        ProviderType(Link link) {
            this(link, false, false);
        }

        ProviderType(Link link, boolean datesEmailConfirmation, boolean datesAccountCreation) {
            this.link = link;
            this.datesEmailConfirmation = datesEmailConfirmation;
            this.datesAccountCreation = datesAccountCreation;
        }

        /** Whether {@code confirmed_at}, not {@code email_verified}, tells that an address is verified. */
        public boolean datesEmailConfirmation() {
            return datesEmailConfirmation;
        }

        /** Whether {@code created_at}, in the user that a sign-in reads, tells when the provider created the account. */
        public boolean datesAccountCreation() {
            return datesAccountCreation;
        }

        public boolean requiresTeam() {
            return link == Link.TEAM;
        }

        public boolean linksDirectly() {
            return link == Link.DIRECT;
        }

        public boolean operatorPinned() {
            return this == FIGMA;
        }

        /** Link-only providers cannot start an unauthenticated sign-in. */
        public boolean isLinkOnly() {
            return !signsIn();
        }

        /** Whether a person can sign in through the type, so that a provider of it keeps an instance open. */
        public boolean signsIn() {
            return this == GITHUB || this == GITLAB || this == OIDC || operatorPinned();
        }
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "server_id", nullable = false, updatable = false)
    private long serverId;

    @Column(name = "registration_id", nullable = false, length = 64, updatable = false)
    private String registrationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 10)
    private ProviderType type;

    @Column(name = "display_name", nullable = false, length = 255)
    private String displayName;

    @Column(name = "base_url", nullable = false, length = 512)
    @Convert(converter = ServerAddress.Storage.class)
    private ServerAddress baseUrl;

    public String getBaseUrl() {
        return baseUrl.value();
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false, cascade = CascadeType.PERSIST)
    @JoinColumn(name = "app_id", nullable = false, updatable = false)
    @Setter(AccessLevel.NONE)
    private IntegrationApp app = new IntegrationApp();

    @PrePersist
    void registerApp() {
        var organization = OrganizationContext.current().orElseThrow();
        if (app.getType() == null && app.getOrganizationId() == null) app.assign(organization.id(), null, serverId);
        requireSignInApp(organization.id());
    }

    @PostLoad
    void verifyApp() {
        requireSignInApp(getOrganizationId());
    }

    private void requireSignInApp(long organizationId) {
        if (!app.permits(organizationId, null, serverId, null, type, baseUrl.value())) {
            throw new IllegalStateException("The app cannot sign in to this organization");
        }
    }

    public String getClientId() {
        return app.getClientId();
    }

    public void setClientId(String clientId) {
        app.setClientId(clientId);
    }

    public String getScopes() {
        return app.getScopes();
    }

    public void setScopes(String scopes) {
        app.setScopes(scopes);
    }

    @Column(name = "identifier_claim", length = 64)
    private @Nullable String identifierClaim;

    @Column(name = "enabled", nullable = false)
    private boolean enabled = true;

    @Column(name = "seeded_from_env", nullable = false)
    private boolean seededFromEnv = false;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /**
     * Normalize on write so the {@code (type, base_url)} uniqueness
     * is meaningful — {@code https://gitlab.lrz.de} and {@code https://gitlab.lrz.de/} are the same
     * instance. An OIDC issuer compares as an exact string (OpenID Connect Core § 3.1.3.7), so it
     * keeps its spelling; set the type first.
     */
    public void setBaseUrl(String baseUrl) {
        this.baseUrl = ServerAddress.forProvider(type.name(), baseUrl);
    }

    /**
     * The version of the row that a sign-in registration is built from. A sign-in completes only against the row
     * version that started it, so an admin who replaces or edits the row meanwhile never gets a subject keyed into
     * the new row's namespace.
     */
    public String registrationVersion() {
        return String.join(
                "|",
                String.valueOf(id),
                String.valueOf(serverId),
                String.valueOf(type),
                baseUrl.value(),
                app.getId().toString(),
                String.valueOf(app.getVersion()),
                getClientId(),
                getScopes(),
                displayName,
                String.valueOf(updatedAt));
    }

    public String clientSecret(SystemSecrets secrets) {
        return app.clientSecret(secrets);
    }

    public void replaceClientSecret(String value, SystemSecrets secrets) {
        app.replaceClientSecret(value, secrets);
    }
}
