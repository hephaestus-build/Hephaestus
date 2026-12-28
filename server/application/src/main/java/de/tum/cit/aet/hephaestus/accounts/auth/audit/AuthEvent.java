package de.tum.cit.aet.hephaestus.accounts.auth.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Monthly partition retention is the only deletion; authorized erasure can redact personal fields.
 * The composite key includes occurred_at because PostgreSQL requires the partition key in every unique index.
 */
@Entity
@Table(name = "auth_event")
@Getter
@NoArgsConstructor
public class AuthEvent {

    @EmbeddedId
    private Id id;

    @Column(name = "account_id")
    @Nullable
    private Long accountId;

    /** The SCM user an earlier {@code USER_VIEW} disclosed, who may have no account. View as user is removed. */
    @Column(name = "viewed_actor_id")
    @Nullable
    private Long viewedActorId;

    @Column(name = "viewed_account_id")
    private @Nullable Long viewedAccountId;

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

    @Column(name = "provider_id")
    @Nullable
    private Long providerId;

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
    // store NULL (AuthEventWriter#captureIp returns null when there is no HttpServletRequest — no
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

    /**
     * Counts of people that earlier research entries carry. A count can describe fewer than 5 people (ADR 0125
     * decision 14). The ledger is append-only, so the rows keep them.
     */
    private static final Map<EventType, Set<String>> WITHHELD_DETAILS = Map.of(
            EventType.RESEARCH_DATASET_RELEASED, Set.of("participants", "results", "feedback"),
            EventType.RESEARCH_REMOVAL_RECORDED, Set.of("removedParticipants"));

    /** The stored details without the members that no reader may show. */
    public @Nullable String getDetails() {
        Set<String> withheld = WITHHELD_DETAILS.get(eventType);
        if (details == null || withheld == null) {
            return details;
        }
        try {
            return JsonMapper.shared().readTree(details) instanceof ObjectNode entry
                    ? entry.remove(withheld).toString()
                    : details;
        } catch (JacksonException e) {
            // Text that is not a JSON object carries no member to withhold.
            return details;
        }
    }

    public enum EventType {
        /** A read through View as user, which ADR 0164 removed. Only earlier rows carry it. */
        USER_VIEW,
        LOGIN,
        PASSKEY_CHANGED,
        PASSKEY_VERIFIED,
        LOGIN_FAILED,
        LOGOUT,
        TOKEN_REFRESH,
        JWT_REVOKED,
        IDENTITY_LINKED,
        IDENTITY_UNLINKED,
        IMPERSONATION_BEGIN,
        IMPERSONATION_END,
        ACCOUNT_DELETED,
        EXPORT_REQUESTED,
        PERSON_DATA_PREVIEWED,
        PERSON_DATA_EXPORTED,
        PERSON_DATA_ERASURE_REQUESTED,
        APP_ROLE_CHANGED,
        // An instance admin blocked or unblocked an account; details carry the status before and after.
        ACCOUNT_STATUS_CHANGED,
        RESEARCH_CONSENT_REVOKED,
        // An instance admin reached a workspace they are not a member of. One marker per access
        // window, not per request — see WorkspaceElevationAuditAdapter.
        WORKSPACE_ELEVATION,
        INSTANCE_EVENT_REPLAYED,
        /** The earlier spelling of {@link #INSTANCE_EVENT_REPLAYED}. Only earlier rows carry it. */
        INSTALLATION_EVENT_REPLAYED,
        // An instance admin's decision on a GitHub App installation: GLOBAL, like the installation's record.
        GITHUB_INSTALLATION_ADOPTED,
        GITHUB_INSTALLATION_DECLINED,
        // A workspace membership change that grants, demotes or removes an owner. Only its refusal for want of a
        // recent sign-in lands here; the change itself is on the workspace's config audit trail.
        WORKSPACE_OWNER_CHANGE,
        // A workspace deletion refused for want of a recent sign-in; the deletion itself is on the config audit trail.
        WORKSPACE_DELETION,
        // Refusal of a provider adoption-fence release without a recent sign-in; success is on config audit.
        PROVIDER_RESOURCE_RELEASE,
        // Historical only: a change of the repository that held a workspace's practices, refused for want of a recent
        // sign-in. Nothing writes it now (ADR 0199).
        PRACTICE_REPOSITORY_CHANGE,
        // A change of a workspace's own AI provider connection, refused for want of a recent sign-in; the change
        // itself is on the workspace's config audit trail.
        WORKSPACE_LLM_CONNECTION_CHANGE,
        // Refusals only. Successful replacements go to config audit, new connections to connection audit.
        WORKSPACE_TOKEN_REPLACEMENT,
        WORKSPACE_TOKEN_CONNECTION,
        WORKSPACE_CREATION_WITH_TOKEN,
        // Instance LLM catalog: GLOBAL, so the workspace-scoped config trail cannot carry it.
        LLM_CONNECTION_CREATED,
        LLM_CONNECTION_UPDATED,
        LLM_CONNECTION_DELETED,
        LLM_MODEL_CREATED,
        LLM_MODEL_UPDATED,
        LLM_MODEL_DELETED,
        LLM_MODEL_PRICE_CHANGED,
        LLM_MODEL_SHARING_CHANGED,
        LLM_SETTINGS_CHANGED,
        // Instance login providers: GLOBAL, and they change how everyone signs in to this instance.
        LOGIN_PROVIDER_CREATED,
        LOGIN_PROVIDER_UPDATED,
        LOGIN_PROVIDER_DELETED,
        // Instance emergency brake: GLOBAL, so the workspace-scoped config trail cannot carry it.
        SILENT_MODE_CHANGED,
        // An instance admin ended the pending restore checks as unproven; details carry how many.
        RESTORE_CHECKS_STOPPED,
        // An instance admin held sends again; details carry the previous and new barrier times and the actions marked.
        RESTORE_HOLD_RAISED,
        // An instance admin confirmed that this database belongs to the configured public address.
        PUBLIC_ADDRESS_CONFIRMED,
        // An instance admin stopped provider changes until the next confirmation.
        PROVIDER_CHANGES_HELD,
        // Who runs this server, its declaration that it is not the employer, and its support resources.
        OPERATOR_STATEMENT_CHANGED,
        // An instance admin removed a login that an earlier person erasure left on a purged personal workspace.
        PERSON_DATA_NAMESPACE_REMEDIED,
        PUBLIC_ACTIVITY_CHANGED,
        // The public usage page: turned on or off, or a released period or figure withdrawn for good (ADR 0153).
        PUBLIC_USAGE_CHANGED,
        PUBLIC_USAGE_WITHDRAWN,
        // Where instance product feedback is filed: GLOBAL, and it changes where personal data goes.
        PRODUCT_FEEDBACK_DESTINATIONS_CHANGED,
        // An admin confirmed that a maintainer finished an erased report's manual step on GitHub.
        PRODUCT_FEEDBACK_CLEANUP_CONFIRMED,
        // An admin sent a saved report into filing. It leaves the instance unless routing keeps it with the admins.
        PRODUCT_FEEDBACK_FILED_BY_ADMIN,
        // A pseudonymous research dataset left the instance, or its downstream removal was attested.
        // Recorded before the bytes are sent, so it proves the release, not that a client received it.
        RESEARCH_DATASET_RELEASED,
        RESEARCH_REMOVAL_RECORDED,
        // An instance admin reserved days against another research export, or made reserved days available.
        RESEARCH_RESERVED_DAYS_CHANGED,
        // An account approved or refused an MCP client for a workspace; details carry the client, the workspace and
        // the scopes (ADR 0110).
        MCP_CLIENT_APPROVED,
        MCP_CLIENT_REFUSED,
        // A workspace admin revoked an MCP client's grant from the workspace console.
        MCP_CLIENT_REVOKED,
    }

    public enum Result {
        SUCCESS,
        FAILURE,
    }

    /**
     * Factory used by {@link AuthEventWriter} — the only sanctioned construction path. Keeps the
     * entity {@code @Getter}-only (append-only invariant). Business fields come via the {@link
     * AuthEventData} parameter object; request-derived metadata is supplied directly.
     */
    public static AuthEvent create(
            AuthEventData data, Long id, Instant occurredAt, @Nullable String ipInet, @Nullable String userAgent) {
        AuthEvent e = new AuthEvent();
        e.id = new Id(id, occurredAt);
        e.eventType = data.type();
        e.result = data.result();
        e.accountId = data.accountId();
        e.viewedActorId = data.viewedActorId();
        e.viewedAccountId = data.viewedAccountId();
        e.actingAccountId = data.actingAccountId();
        e.failureReason = data.failureReason();
        e.providerId = data.gitProviderId();
        e.workspaceId = data.workspaceId();
        e.identityId = data.identityId();
        e.ipInet = ipInet;
        e.userAgent = userAgent;
        e.details = data.details();
        e.elevatedViaInstanceAdmin = data.elevatedViaInstanceAdmin();
        return e;
    }

    @Embeddable
    @Getter
    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    public static class Id implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Column(name = "id", nullable = false)
        private Long id;

        @Column(name = "occurred_at", nullable = false)
        private Instant occurredAt;
    }
}
