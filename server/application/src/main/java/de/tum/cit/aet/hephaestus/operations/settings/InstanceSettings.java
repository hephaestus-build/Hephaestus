package de.tum.cit.aet.hephaestus.operations.settings;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/**
 * Singleton instance-wide settings row (id = {@link #SINGLETON_ID}). Deliberately not
 * workspace-scoped — listed in {@code WorkspaceScopedTables.GLOBAL_TABLES}.
 */
@Entity
@Table(name = "instance_settings")
@Getter
@Setter
@NoArgsConstructor
public class InstanceSettings {

    public static final long SINGLETON_ID = 1L;

    @Id
    private Long id;

    @Column(name = "public_activity_allowed")
    private @Nullable Boolean publicActivityAllowed;

    /** Whether the public usage page answers (ADR 0153). Null: the configured default decides. */
    @Column(name = "public_usage_allowed")
    private @Nullable Boolean publicUsageAllowed;

    /**
     * What an instance admin withdrew from the public usage page, in the stored form of {@code PublicUsageState}. Only
     * ever grows: a withdrawal is final.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "public_usage_withdrawn", nullable = false, columnDefinition = "jsonb")
    @ColumnDefault("jsonb_build_array()")
    private List<String> publicUsageWithdrawn = new ArrayList<>();

    @Version
    @Column(name = "version", nullable = false)
    @ColumnDefault("0")
    private long version;

    @Column(name = "silent_mode_engaged", nullable = false)
    @ColumnDefault("true")
    private boolean silentModeEngaged;

    /** Why the brake was engaged; cleared on release. */
    @Column(name = "silent_mode_reason", length = 500)
    private @Nullable String silentModeReason;

    @Column(name = "silent_mode_changed_at")
    private Instant silentModeChangedAt;

    /** Stable account reference of the administrator; old display-login attribution is not migrated. */
    @Column(name = "silent_mode_changed_by_account_id")
    private @Nullable Long silentModeChangedByAccountId;

    /** Who runs this server (ADR 0125 decision 10). Null: the operator has not said. */
    @Column(name = "operator_name", length = 200)
    private @Nullable String operatorName;

    @Column(name = "operator_statement_url", length = 2000)
    private @Nullable String operatorStatementUrl;

    /** The operator's declaration that it is not the employer of the people who use this server. */
    @Column(name = "operator_not_employer", nullable = false)
    @ColumnDefault("false")
    private boolean operatorNotEmployer;

    /** Where a person finds human help, in the operator's words (ADR 0157 decision 12). Plain text with links. */
    @Column(name = "support_resources", length = 4000)
    private @Nullable String supportResources;

    /**
     * When the last database restore finished, set once per restore by the erasure recovery (ADR 0140 decision 8). Null:
     * the instance was never restored. A client that reads a new value drops its cached data.
     */
    @Column(name = "restored_at")
    private @Nullable Instant restoredAt;

    /** The recovery point of that restore: the time of the backup that the database came from. */
    @Column(name = "restore_point")
    private @Nullable Instant restorePoint;

    /**
     * When the migration ran that stopped reviews from reading earlier reviews' records ({@code ReviewHistoryStart}).
     * The migration writes it once. Null: the instance had no review then.
     */
    @Column(name = "review_history_since")
    private @Nullable Instant reviewHistorySince;

    /**
     * The public origin that this database belongs to. Hephaestus changes nothing at a provider while its configured
     * address has another origin, because webhooks and tokens can belong to the server at this address. Null: no server
     * stored its address yet.
     */
    @Column(name = "public_address", length = 512)
    private @Nullable String publicAddress;

    /** When an instance admin confirmed {@link #publicAddress}. Null: a server start or a webhook check stored it. */
    @Column(name = "public_address_confirmed_at")
    private @Nullable Instant publicAddressConfirmedAt;

    /** Whether provider changes wait for an instance admin, whatever address is stored. */
    @Column(name = "provider_changes_held", nullable = false)
    @ColumnDefault("false")
    private boolean providerChangesHeld;

    static InstanceSettings failSafeDefault() {
        InstanceSettings settings = new InstanceSettings();
        settings.setId(SINGLETON_ID);
        settings.setSilentModeEngaged(true);
        return settings;
    }
}
