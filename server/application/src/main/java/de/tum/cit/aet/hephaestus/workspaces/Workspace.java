package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;
import de.tum.cit.aet.hephaestus.workspaces.exception.WorkspaceLifecycleViolationException;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceResumeBlockedException;
import de.tum.cit.aet.hephaestus.workspaces.validation.WorkspaceSlug;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.LongStream;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

// Integration credentials and provider configuration belong to connection rows, outside the tenant entity.
@Entity
// Sync timestamps must not restore administrative fields from an earlier managed snapshot.
@DynamicUpdate
@Table(
        name = "workspace",
        indexes = @Index(name = "idx_workspace_membership_connection", columnList = "membership_connection_id"))
@Getter
@Setter
@NoArgsConstructor
@ToString
public class Workspace {

    @Column(nullable = false)
    @ColumnDefault("false")
    private boolean adminPasskeyRequired;

    /** Canonical PostgreSQL date ranges. Recovery keeps days reserved after the journal is pruned. */
    @Column(name = "recovered_research_periods", columnDefinition = "text", insertable = false, updatable = false)
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ToString.Exclude
    private @Nullable String recoveredResearchPeriods;

    /** This workspace's own support resources. Null: the instance's apply. */
    @Column(name = "support_resources", length = 4000)
    @ToString.Exclude
    private @Nullable String supportResources;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Last completed provider roster import */
    private @Nullable Instant membersSyncedAt;

    // Identity & Display

    @Column(name = "slug", unique = true, nullable = false, length = 64)
    @NotBlank(message = "Workspace slug is required")
    @WorkspaceSlug
    private String workspaceSlug;

    /** Human-readable name shown in UI (e.g., "TUM Applied Software Engineering") */
    @Column(name = "display_name", nullable = false, length = 120)
    @NotBlank(message = "Display name is required")
    private String displayName;

    /**
     * The three stored choices of the public activity page. The page is removed, so nothing reads or changes them, and
     * no migration drops them.
     */
    @Column(name = "public_activity_enabled", nullable = false)
    @Setter(AccessLevel.NONE)
    @NotNull(message = "Public activity setting is required")
    @ColumnDefault("false")
    private Boolean publicActivityEnabled = false;

    @Column(name = "public_activity_search_engines", nullable = false)
    @Setter(AccessLevel.NONE)
    @ColumnDefault("false")
    private boolean publicActivitySearchEngines;

    @Column(name = "public_activity_contributors_without_account", nullable = false)
    @Setter(AccessLevel.NONE)
    @ColumnDefault("false")
    private boolean publicActivityContributorsWithoutAccount;

    /**
     * Current lifecycle state of the workspace.
     *
     * @see WorkspaceStatus for valid states and transitions
     * @see WorkspaceLifecycleService for state transition operations
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    @NotNull(message = "Status is required")
    @NonNull
    @Setter(AccessLevel.NONE)
    private WorkspaceStatus status = WorkspaceStatus.ACTIVE;

    @Setter(AccessLevel.NONE)
    private @Nullable Instant suspendedByAdminAt;

    /** When GitHub reported the uninstall of the installation that the workspace used. It holds the workspace paused. */
    @Setter(AccessLevel.NONE)
    private @Nullable Instant closingAt;

    /** How long a closed workspace stays after an owner confirms its erasure. */
    public static final Duration ERASURE_GRACE = Duration.ofDays(30);

    public static final int ACCOUNT_LOGIN_MAX_LENGTH = 255;

    /**
     * From this time on, the closed workspace is erased unless the app is installed again first. Only an owner's
     * confirmation sets it.
     */
    @Setter(AccessLevel.NONE)
    private @Nullable Instant eraseAfter;

    /**
     * When an owner deleted the workspace. It is set until the workspace is erased, so a deletion that failed or whose
     * server stopped is found and finished.
     */
    @Setter(AccessLevel.NONE)
    private @Nullable Instant deletionRequestedAt;

    /** Fixed at creation: the database refuses a change of kind or owner. */
    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, length = 16, updatable = false)
    @ColumnDefault("'TEAM'")
    @Setter(AccessLevel.NONE)
    private WorkspaceKind kind = WorkspaceKind.TEAM;

    /**
     * The workspace's authorization generation (ADR 0134). Only the database writes it, on a narrowing; a flush never
     * writes it, so it cannot put back an older value. A boundary reads it fresh through {@code AuthorityGenerations}.
     */
    @Column(name = "authority_generation", nullable = false, insertable = false, updatable = false)
    @ColumnDefault("0")
    @Setter(AccessLevel.NONE)
    private long authorityGeneration;

    /** The account that owns a personal space; empty for a team workspace. */
    @Column(name = "personal_account_id", unique = true, updatable = false)
    @Setter(AccessLevel.NONE)
    private @Nullable Long personalAccountId;

    // Git Provider Account

    @Column(name = "account_login", length = ACCOUNT_LOGIN_MAX_LENGTH)
    private @Nullable String accountLogin;

    /**
     * When a person erasure replaced this purged workspace's provider namespace with {@code erased-<id>}. Set once, so
     * a later erasure step or purge never renames the workspace again.
     */
    @Column(name = "namespace_erased_at")
    private @Nullable Instant namespaceErasedAt;

    /**
     * When a person erasure found the namespace still in use and left its erasure to this workspace's purge, or when the
     * workspace was bound to the account of a person who was erased before. Cleared when the namespace is erased.
     */
    @Column(name = "namespace_erasure_pending_at")
    private @Nullable Instant namespaceErasurePendingAt;

    /** Whether the git provider account is an organization/group or individual user */
    @Enumerated(EnumType.STRING)
    @Column(name = "account_type", length = 10)
    private @Nullable AccountType accountType;

    /**
     * The connection whose provider roles also give ADMIN here. Whether it lets people join is in
     * {@link #memberConnectionIds}, as for every other connection.
     */
    @Column(name = "membership_connection_id")
    private @Nullable Long membershipConnectionId;

    /**
     * The connections whose people can join. A connection that ended keeps its entry, so a reconnect lets the same
     * people join again. Connections verifies the grant before each roster change.
     */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @ColumnDefault("'{}'::bigint[]")
    @Column(name = "member_connection_ids", nullable = false)
    @Setter(AccessLevel.NONE)
    private long[] memberConnectionIds = new long[0];

    public boolean membersJoinFrom(long connectionId) {
        return LongStream.of(memberConnectionIds).anyMatch(id -> id == connectionId);
    }

    public void letMembersJoinFrom(long connectionId, boolean join) {
        var others = LongStream.of(memberConnectionIds).filter(id -> id != connectionId);
        memberConnectionIds = (join ? LongStream.concat(others, LongStream.of(connectionId)) : others)
                .sorted()
                .toArray();
    }

    /**
     * Whether a complete reading of the connection that sets roles ends every membership that it does not list and that
     * nothing else holds. A person whom an admin brings back then stays only while the provider lists them.
     */
    boolean followsRoster() {
        return membershipConnectionId != null && membersJoinFrom(membershipConnectionId);
    }

    /** The connection that now has the same account takes the place of the earlier one. */
    void replaceMemberConnection(long earlier, long now) {
        if (!membersJoinFrom(earlier)) return;
        letMembersJoinFrom(earlier, false);
        letMembersJoinFrom(now, true);
    }

    void forgetMemberConnections() {
        membershipConnectionId = null;
        memberConnectionIds = new long[0];
    }

    // Audit Timestamps

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;

    // Practice reviews

    @Embedded
    @Valid
    private WorkspaceFeatures features = new WorkspaceFeatures();

    public boolean isPersonal() {
        return kind == WorkspaceKind.PERSONAL;
    }

    /** Builds an active team workspace. */
    public static Workspace create(
            String slug, String displayName, @Nullable String accountLogin, @Nullable AccountType accountType) {
        if ((accountLogin == null) != (accountType == null) || (accountLogin != null && accountLogin.isBlank())) {
            throw new IllegalArgumentException("Invalid workspace source account");
        }
        var workspace = new Workspace();
        workspace.workspaceSlug = slug;
        workspace.displayName = displayName;
        workspace.accountLogin = accountLogin;
        workspace.accountType = accountType;
        return workspace;
    }

    /** Records the admin pause, also of a closed workspace. Returns whether status changed. */
    public boolean suspend() {
        return pause();
    }

    private boolean pause() {
        boolean changed = moveTo(WorkspaceStatus.SUSPENDED, "suspend");
        if (suspendedByAdminAt == null) suspendedByAdminAt = Instant.now();
        return changed;
    }

    /**
     * Clears only the admin pause. Returns whether status changed.
     *
     * @throws WorkspaceLifecycleViolationException if an owner's deletion runs
     */
    public boolean resume() {
        refuseWhileDeletionRuns();
        if (closingAt != null) {
            throw new WorkspaceResumeBlockedException(
                    "The GitHub App was uninstalled. Install it again on the same GitHub organization or personal"
                            + " account to reopen this workspace.");
        }
        suspendedByAdminAt = null;
        return moveTo(WorkspaceStatus.ACTIVE, "resume");
    }

    /** The uninstall of the installation in use pauses the workspace until it is installed again. Returns whether status changed. */
    public boolean close() {
        boolean changed = moveTo(WorkspaceStatus.SUSPENDED, "close");
        if (closingAt == null) closingAt = Instant.now();
        return changed;
    }

    /**
     * A new installation on the same account ends the closing. An admin pause stays. Returns whether the workspace
     * was closed.
     */
    public boolean reopen() {
        if (closingAt == null) return false;
        closingAt = null;
        eraseAfter = null;
        if (suspendedByAdminAt == null) moveTo(WorkspaceStatus.ACTIVE, "resume");
        return true;
    }

    /**
     * An owner confirms that the closed workspace may be erased {@link #ERASURE_GRACE} later. A repeated confirmation
     * keeps the first date. Returns whether this call set the date.
     *
     * @throws WorkspaceLifecycleViolationException if the workspace is not closed, or an owner's deletion runs
     */
    public boolean scheduleErasure(Instant now) {
        refuseWhileDeletionRuns();
        if (closingAt == null)
            throw new WorkspaceLifecycleViolationException(
                    "Only a closed workspace can be erased this way. Delete it in its settings instead.");
        if (eraseAfter != null) return false;
        eraseAfter = now.plus(ERASURE_GRACE);
        return true;
    }

    /**
     * An owner keeps the closed workspace after all. Returns whether an erasure date was set.
     *
     * @throws WorkspaceLifecycleViolationException if an owner's deletion runs: it may have removed connections already
     */
    public boolean cancelErasure() {
        refuseWhileDeletionRuns();
        if (eraseAfter == null) return false;
        eraseAfter = null;
        return true;
    }

    /** Whether the closed workspace has reached its erasure date. */
    public boolean dueForErasure(Instant now) {
        return status == WorkspaceStatus.SUSPENDED
                && closingAt != null
                && eraseAfter != null
                && !eraseAfter.isAfter(now);
    }

    private void refuseWhileDeletionRuns() {
        if (deletionRequestedAt != null)
            throw new WorkspaceLifecycleViolationException(
                    "An owner deleted this workspace, and Hephaestus is finishing the deletion. You cannot stop it.");
    }

    /**
     * An owner deletes the workspace. The admin pause closes it until the purge: neither {@link #resume} nor a new
     * installation ends it, so nobody works in a workspace that is about to go, and no new work holds the purge back. A repeated
     * deletion keeps the first time, so the overdue gauge measures the whole wait. Returns whether this call set the time.
     */
    boolean requestDeletion(Instant now) {
        if (deletionRequestedAt != null) return false;
        pause();
        deletionRequestedAt = now;
        return true;
    }

    /** Whether an owner's deletion that started before {@code time} never ended. */
    boolean deletionStartedBefore(Instant time) {
        return status != WorkspaceStatus.PURGED && deletionRequestedAt != null && deletionRequestedAt.isBefore(time);
    }

    /** Only {@link WorkspaceLifecycleService#purgeWorkspace}, which first runs every purge contributor, purges. */
    boolean markPurged() {
        suspendedByAdminAt = null;
        closingAt = null;
        eraseAfter = null;
        deletionRequestedAt = null;
        return moveTo(WorkspaceStatus.PURGED, "purge");
    }

    private boolean moveTo(WorkspaceStatus next, String action) {
        if (status == next) return false;
        if (!status.canTransitionTo(next)) {
            // PURGED is the only state without exits.
            throw new WorkspaceLifecycleViolationException(
                    "The workspace “" + workspaceSlug + "” is purged. You cannot " + action + " it.");
        }
        status = next;
        return true;
    }

    @PrePersist
    public void prePersist() {
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    @PreUpdate
    public void preUpdate() {
        this.updatedAt = Instant.now();
    }

    // Nested Enums

    /**
     * Workspace lifecycle states. A suspended workspace runs no sync and processes no webhook, except a notice that a
     * provider removed its app and the control events of its GitHub App installation. A purged workspace has lost its data and
     * stays purged: the {@code guard_workspace} trigger refuses any change of its status as well.
     */
    public enum WorkspaceStatus implements Lifecycle<WorkspaceStatus> {
        /** Workspace is fully operational */
        ACTIVE,
        /** Workspace is temporarily disabled (billing, maintenance, etc.) */
        SUSPENDED,
        /** The workspace has lost its data. */
        PURGED;

        private static final Map<WorkspaceStatus, Set<WorkspaceStatus>> LEGAL = Map.of(
                ACTIVE, Set.of(SUSPENDED, PURGED),
                SUSPENDED, Set.of(ACTIVE, PURGED),
                PURGED, Set.of());

        @Override
        public boolean canTransitionTo(WorkspaceStatus next) {
            return Objects.requireNonNull(LEGAL.get(this)).contains(next);
        }
    }
}
