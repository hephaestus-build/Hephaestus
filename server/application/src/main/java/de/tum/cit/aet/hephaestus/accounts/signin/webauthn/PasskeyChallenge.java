package de.tum.cit.aet.hephaestus.accounts.signin.webauthn;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationOwned;
import jakarta.persistence.Column;
import jakarta.persistence.ConstraintMode;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

@Entity
@Table(
        name = "passkey_challenge",
        indexes = {
            @Index(name = "ix_passkey_challenge_account", columnList = "organization_id, account_id"),
            @Index(name = "ix_passkey_challenge_expiry", columnList = "expires_at")
        })
@Getter
@NoArgsConstructor
public class PasskeyChallenge extends OrganizationOwned {
    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "account_id", foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
    private @Nullable Account account;

    @Column(nullable = false)
    private UUID tokenId;

    @Column(nullable = false, length = 16)
    private String purpose;

    @Column(nullable = false, columnDefinition = "text")
    private String optionsJson;

    @Column(nullable = false)
    private Instant expiresAt;

    public PasskeyChallenge(
            @Nullable Account account, UUID tokenId, String purpose, String optionsJson, Instant expiresAt) {
        this.id = UUID.randomUUID();
        this.account = account;
        this.tokenId = tokenId;
        this.purpose = purpose;
        this.optionsJson = optionsJson;
        this.expiresAt = expiresAt;
    }
}
