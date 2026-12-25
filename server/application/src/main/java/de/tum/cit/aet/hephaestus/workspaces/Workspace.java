package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;
import de.tum.cit.aet.hephaestus.workspaces.exception.WorkspaceLifecycleViolationException;
import de.tum.cit.aet.hephaestus.workspaces.settings.PracticeReviewSettings;
import de.tum.cit.aet.hephaestus.workspaces.spi.LlmBudgetOrigin;
import de.tum.cit.aet.hephaestus.workspaces.spi.NewWorkspaceBudget;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceResumeBlockedException;
import de.tum.cit.aet.hephaestus.workspaces.validation.WorkspaceSlug;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.DynamicUpdate;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

// Integration credentials and provider configuration belong to connection rows, outside the tenant entity.
@Entity
// Sync timestamps must not restore administrative fields from an earlier managed snapshot.
@DynamicUpdate
@Table(name = "workspace")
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

    @Column(name = "practice_catalog_installed_at")
    private @Nullable Instant practiceCatalogInstalledAt;

    /** This workspace's own support resources. Null: the instance's apply. */
    @Column(name = "support_resources", length = 4000)
    @ToString.Exclude
    private @Nullable String supportResources;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // Sync Timestamps - Track last successful sync for each data domain
    // Used by sync services to determine incremental fetch windows

    /** Last sync time for organization users (collaborators with repo access) */
    private @Nullable Instant usersSyncedAt;

    /** Last sync time for organization teams structure */
    private @Nullable Instant teamsSyncedAt;

    /** Last completed provider roster import */
    private @Nullable Instant membersSyncedAt;

    /** Last sync time for sub-issue relationships (parent-child) via GraphQL */
    private @Nullable Instant subIssuesSyncedAt;

    /** Last sync time for organization issue types via GraphQL */
    private @Nullable Instant issueTypesSyncedAt;

    /** Last sync time for issue dependencies (blocked_by/blocking) via GraphQL */
    private @Nullable Instant issueDependenciesSyncedAt;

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
     * When {@code true}, the dedicated public activity page can publish public repository activity.
     * Defaults to {@code false} for privacy.
     */
    @Column(name = "public_activity_enabled", nullable = false)
    @NotNull(message = "Public activity setting is required")
    @ColumnDefault("false")
    private Boolean publicActivityEnabled = false;

    @Column(name = "public_activity_search_engines", nullable = false)
    @ColumnDefault("false")
    private boolean publicActivitySearchEngines;

    /**
     * Whether the public page lists contributors who have no account that chose to show. Off by default: the page
     * then counts them without naming them (GDPR Art. 25(2), data protection by default).
     */
    @Column(name = "public_activity_contributors_without_account", nullable = false)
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

    @Setter(AccessLevel.NONE)
    private @Nullable Instant suspendedByProviderAt;

    /** When GitHub reported the uninstall of the installation that the workspace used. It holds the workspace paused. */
    @Setter(AccessLevel.NONE)
    private @Nullable Instant closingAt;

    /** How long a closed workspace stays after an owner confirms its erasure. */
    public static final Duration ERASURE_GRACE = Duration.ofDays(30);

    public static final int ACCOUNT_LOGIN_MAX_LENGTH = 120;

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

    // Repository Monitoring

    @OneToMany(
            mappedBy = "workspace",
            cascade = {CascadeType.PERSIST, CascadeType.REMOVE},
            orphanRemoval = true)
    @ToString.Exclude
    private Set<RepositoryToMonitor> repositoriesToMonitor = new HashSet<>();

    // Git Provider Account

    @Column(name = "account_login", nullable = false, length = ACCOUNT_LOGIN_MAX_LENGTH)
    @NotBlank(message = "Account login is required")
    private String accountLogin;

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
    @Column(name = "account_type", nullable = false, length = 10)
    @NotNull(message = "Account type is required")
    private AccountType accountType;

    /** Repository selection mode: ALL repositories or SELECTED subset */
    @Enumerated(EnumType.STRING)
    @Column(name = "repository_selection")
    private RepositorySelection repositorySelection;

    @Column(name = "organization_id", unique = true)
    private @Nullable Long organizationId;

    // Audit Timestamps

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;

    // Practice reviews

    @Embedded
    @Valid
    private WorkspaceFeatures features = new WorkspaceFeatures();

    // AI configuration

    // Only instance admins set the cap on instance-funded spend. Null with an origin is no limit; null without one is
    // no choice yet.
    @Column(name = "monthly_llm_budget_usd", precision = 10, scale = 2)
    @Setter(AccessLevel.NONE)
    private @Nullable BigDecimal monthlyLlmBudgetUsd;

    @Enumerated(EnumType.STRING)
    @Column(name = "monthly_llm_budget_unlimited_origin", length = 16)
    @Setter(AccessLevel.NONE)
    private @Nullable LlmBudgetOrigin monthlyLlmBudgetUnlimitedOrigin;

    // Workspace admins control own-provider spend; its cap is separate from the instance-funded cap.
    @Column(name = "monthly_byo_llm_budget_usd", precision = 10, scale = 2)
    @Setter(AccessLevel.NONE)
    private @Nullable BigDecimal monthlyByoLlmBudgetUsd;

    @Enumerated(EnumType.STRING)
    @Column(name = "monthly_byo_llm_budget_unlimited_origin", length = 16)
    @Setter(AccessLevel.NONE)
    private @Nullable LlmBudgetOrigin monthlyByoLlmBudgetUnlimitedOrigin;

    @Embedded
    @Valid
    private PracticeReviewSettings reviewSettings = new PracticeReviewSettings();

    /**
     * Null-safe accessor: Hibernate sets the embeddable to {@code null} when every column is null.
     */
    public PracticeReviewSettings getReviewSettings() {
        if (reviewSettings == null) {
            reviewSettings = new PracticeReviewSettings();
        }
        return reviewSettings;
    }

    public boolean isPersonal() {
        return kind == WorkspaceKind.PERSONAL;
    }

    /**
     * The one way to build a team workspace: active, with public activity off until an admin turns it on, and with the
     * instance's default shared-model budget. Without a default, nobody has chosen that budget yet. The budget of the
     * workspace's own provider always starts without a choice: its admins choose it.
     */
    public static Workspace create(
            String slug,
            String displayName,
            String accountLogin,
            AccountType accountType,
            NewWorkspaceBudget sharedModelBudget) {
        var workspace = new Workspace();
        workspace.workspaceSlug = slug;
        workspace.displayName = displayName;
        workspace.publicActivityEnabled = false;
        workspace.accountLogin = accountLogin;
        workspace.accountType = accountType;
        if (sharedModelBudget.isSet()) {
            workspace.chooseInstanceLlmBudget(sharedModelBudget.amountUsd());
        }
        return workspace;
    }

    /**
     * A person's choice for the shared-model budget: a monthly amount in USD, zero pausing paid calls, or no limit when
     * {@code amountUsd} is null.
     */
    public void chooseInstanceLlmBudget(@Nullable BigDecimal amountUsd) {
        monthlyLlmBudgetUsd = amountUsd;
        monthlyLlmBudgetUnlimitedOrigin = amountUsd == null ? LlmBudgetOrigin.ADMIN : null;
    }

    /** {@link #chooseInstanceLlmBudget} for the budget of the workspace's own provider. */
    public void chooseOwnProviderLlmBudget(@Nullable BigDecimal amountUsd) {
        monthlyByoLlmBudgetUsd = amountUsd;
        monthlyByoLlmBudgetUnlimitedOrigin = amountUsd == null ? LlmBudgetOrigin.ADMIN : null;
    }

    /** Records the admin pause even if the provider already paused the workspace. Returns whether status changed. */
    public boolean suspend() {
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
                    "The GitHub App was uninstalled. Install it again on the same GitHub organization or personal account to reopen this workspace.");
        }
        if (suspendedByProviderAt != null) {
            throw new WorkspaceResumeBlockedException(
                    "The provider still suspends this workspace. Resume the installation at the provider first.");
        }
        suspendedByAdminAt = null;
        return moveTo(WorkspaceStatus.ACTIVE, "resume");
    }

    /** A provider cannot release an admin pause, or lose its own pause when the admin acts. */
    public boolean suspendByProvider() {
        boolean changed = moveTo(WorkspaceStatus.SUSPENDED, "suspend");
        if (suspendedByProviderAt == null) suspendedByProviderAt = Instant.now();
        return changed;
    }

    public boolean resumeByProvider() {
        if (suspendedByProviderAt == null) return false;
        suspendedByProviderAt = null;
        return activateIfUnpaused();
    }

    /** The uninstall of the installation in use pauses the workspace until it is installed again. Returns whether status changed. */
    public boolean close() {
        boolean changed = moveTo(WorkspaceStatus.SUSPENDED, "close");
        if (closingAt == null) closingAt = Instant.now();
        return changed;
    }

    /**
     * A new installation on the same account ends the closing. An admin or provider pause stays. Returns whether the
     * workspace was closed.
     */
    public boolean reopen() {
        if (closingAt == null) return false;
        closingAt = null;
        eraseAfter = null;
        activateIfUnpaused();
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
     * An owner deletes the workspace. The admin pause closes it until the purge: neither {@link #resume} nor the provider
     * ends it, so nobody works in a workspace that is about to go, and no new work holds the purge back. A repeated
     * deletion keeps the first time, so the overdue gauge measures the whole wait. Returns whether this call set the time.
     */
    boolean requestDeletion(Instant now) {
        if (deletionRequestedAt != null) return false;
        suspend();
        deletionRequestedAt = now;
        return true;
    }

    /** Whether an owner's deletion that started before {@code time} never ended. */
    boolean deletionStartedBefore(Instant time) {
        return status != WorkspaceStatus.PURGED && deletionRequestedAt != null && deletionRequestedAt.isBefore(time);
    }

    private boolean activateIfUnpaused() {
        return suspendedByAdminAt == null
                && suspendedByProviderAt == null
                && closingAt == null
                && moveTo(WorkspaceStatus.ACTIVE, "resume");
    }

    /** Only {@link WorkspaceLifecycleService#purgeWorkspace}, which first runs every purge contributor, purges. */
    boolean markPurged() {
        suspendedByAdminAt = null;
        suspendedByProviderAt = null;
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
