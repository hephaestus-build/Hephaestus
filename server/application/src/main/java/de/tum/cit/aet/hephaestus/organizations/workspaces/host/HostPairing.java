package de.tum.cit.aet.hephaestus.organizations.workspaces.host;

import de.tum.cit.aet.hephaestus.accounts.sessions.clientsession.InstalledClientKind;
import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationOwned;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * A host's pairing request (ADR 0175). It precedes any authority: it holds no content, only the hash of the host's
 * code, the three codes that the approval page shows, the host's S256 challenge, the kind and label of the host and,
 * once approved, the approving account. It names no workspace, because the session that redemption opens covers every
 * workspace of the account. It is deleted at redemption, refusal, a wrong pick or expiry. Only a client session authorizes
 * anything.
 */
@Entity
@Table(
        name = "host_pairing",
        uniqueConstraints = @UniqueConstraint(name = "uk_host_pairing_code", columnNames = "code_hash"),
        indexes =
                @Index(name = "idx_host_pairing_approved_account", columnList = "organization_id, approved_account_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class HostPairing extends OrganizationOwned {

    /** Refusal, expiry and redemption delete the row, so approval is the one transition it records. */
    public enum Status implements Lifecycle<Status> {
        PENDING,
        APPROVED;

        @Override
        public boolean canTransitionTo(Status next) {
            return this == PENDING && next == APPROVED;
        }
    }

    @Id
    @Column(name = "id", nullable = false, columnDefinition = "UUID")
    private UUID id;

    @Column(name = "code_hash", nullable = false, length = 64)
    private String codeHash;

    @Column(name = "code_challenge", nullable = false, length = 128)
    private String codeChallenge;

    @Enumerated(EnumType.STRING)
    @Column(name = "client_kind", nullable = false, length = 32)
    private InstalledClientKind clientKind;

    /** What the member calls the host's install, as the host sent it; the session list shows it. */
    @Column(name = "device_label", nullable = false, length = 64)
    private String deviceLabel;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private Status status;

    @Column(name = "approved_account_id")
    private @Nullable Long approvedAccountId;

    /** The codes that the approval page shows, comma-separated in display order: the host's code and two others. */
    @Column(name = "code_choices", nullable = false, length = 26)
    private String codeChoices;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;
}
