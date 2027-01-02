package de.tum.cit.aet.hephaestus.accounts.signin.audit;

import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventData;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventWriter;
import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/**
 * Monthly partition retention is the only deletion; authorized erasure can redact personal fields.
 * The composite key includes occurred_at because PostgreSQL requires the partition key in every unique index.
 */
@Entity(name = "AuthEvent")
@Table(name = "auth_event")
@Getter
@NoArgsConstructor
public class StoredAuthEvent implements AuthEvent {
    /** An event of the installation itself has no customer. */
    @Generated(event = org.hibernate.generator.EventType.INSERT)
    @ColumnDefault("(NULLIF(current_setting('hephaestus.organization_id'::text, true), ''::text))::bigint")
    @Column(name = "organization_id", insertable = false, updatable = false)
    private @Nullable Long organizationId;

    @EmbeddedId
    private Id id;

    @Column(name = "account_id")
    @Nullable
    private Long accountId;

    @Column(name = "acting_account_id")
    @Nullable
    private Long actingAccountId;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, length = 48)
    private EventType eventType;

    @Enumerated(EnumType.STRING)
    @Column(name = "result", nullable = false, length = 16)
    private Result result;

    @Column(name = "failure_reason", length = 64)
    @Nullable
    private String failureReason;

    @Column(name = "server_id")
    @Nullable
    private Long serverId;

    @Column(name = "workspace_id")
    @Nullable
    private Long workspaceId;

    @Column(name = "identity_id")
    @Nullable
    private Long identityId;

    // Bind the String through the INET JDBC type (see IssuedJwt.ipInet) — otherwise Hibernate emits
    // a
    // varchar and the insert fails against the `inet` column. Nullable for two reasons: the GDPR
    // Art. 17
    // sweep redacts the IP to NULL on erasure (AccountPurger#anonymizeAuditRows), and off-request
    // writes
    // store NULL (AccountAuthEventWriter#captureIp returns null when there is no HttpServletRequest — no
    // sentinel).
    @Column(name = "ip_inet", columnDefinition = "inet")
    @JdbcTypeCode(SqlTypes.INET)
    @Nullable
    private String ipInet;

    @Column(name = "user_agent", length = 512)
    @Nullable
    private String userAgent;

    @Column(name = "details", columnDefinition = "text")
    @Nullable
    private String details;

    // False means elevation was not recorded; it does not prove membership authority.
    @ColumnDefault("false")
    @Column(name = "elevated_via_instance_admin", nullable = false)
    private boolean elevatedViaInstanceAdmin;

    @Column(name = "emergency_access_id")
    private @Nullable Long emergencyAccessId;

    /**
     * Factory used by {@link AuthEventWriter} — the only sanctioned construction path. Keeps the
     * entity {@code @Getter}-only (append-only invariant). Business fields come via the {@link
     * AuthEventData} parameter object; request-derived metadata is supplied directly.
     */
    public static StoredAuthEvent create(
            AuthEventData data, Long id, Instant occurredAt, @Nullable String ipInet, @Nullable String userAgent) {
        StoredAuthEvent e = new StoredAuthEvent();
        e.id = new Id(id, occurredAt);
        e.eventType = data.type();
        e.result = data.result();
        e.accountId = data.accountId();
        e.actingAccountId = data.actingAccountId();
        e.failureReason = data.failureReason();
        e.serverId = data.gitServerId();
        e.workspaceId = data.workspaceId();
        e.identityId = data.identityId();
        e.ipInet = ipInet;
        e.userAgent = userAgent;
        e.details = data.details();
        e.emergencyAccessId = data.emergencyAccessId();
        e.elevatedViaInstanceAdmin = e.emergencyAccessId != null;
        return e;
    }
}
