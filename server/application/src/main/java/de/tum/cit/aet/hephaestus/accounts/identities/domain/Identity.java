package de.tum.cit.aet.hephaestus.accounts.identities.domain;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationOwned;
import jakarta.persistence.Column;
import jakarta.persistence.ConstraintMode;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.CreationTimestamp;
import org.jspecify.annotations.Nullable;

/** An exact provider identity. Display data belongs to the provider mirror. */
@Entity
@Table(
        name = "identity",
        indexes = @Index(name = "ix_identity_person", columnList = "server_id, provider_user_key, provider_team_id"))
@Getter
@Setter
@NoArgsConstructor
public class Identity extends OrganizationOwned {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false, foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
    private Account account;

    @Column(name = "server_id", nullable = false)
    private Long serverId;

    @Column(name = "provider_user_key", nullable = false, length = 255)
    private String providerUserKey;

    @Column(name = "provider_team_id", nullable = false, length = 255)
    @ColumnDefault("''")
    private String providerTeamId = "";

    @Column(name = "identifier", length = 64)
    private @Nullable String identifier;

    @CreationTimestamp
    @Column(name = "linked_at", nullable = false, updatable = false)
    private Instant linkedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "linked_via", nullable = false, length = 16)
    private LinkedVia linkedVia = LinkedVia.SIGN_IN;

    @Column(name = "last_login_at")
    private @Nullable Instant lastLoginAt;

    @Column(name = "disabled_at")
    private @Nullable Instant disabledAt;

    public enum LinkedVia {
        ROSTER,
        SIGN_IN,
        MANUAL,
    }
}
