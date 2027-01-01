package de.tum.cit.aet.hephaestus.accounts.account.domain;

import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationOwned;
import de.tum.cit.aet.hephaestus.platform.web.OpenWireCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.UpdateTimestamp;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * One human principal across workspaces. Roster identities can own an unclaimed account. A verified
 * sign-in claims its exact provider key. Email is contact data, never ownership proof.
 */
@Entity
// account_status_narrows_authority is a BEFORE UPDATE trigger, so an UPDATE that names the unique passkey handle
// locks the row FOR UPDATE and holds back every insert that references the account.
@DynamicUpdate
@Table(name = "account")
@Getter
@Setter
@NoArgsConstructor
public class Account extends OrganizationOwned {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private @Nullable Long id;

    @Column(name = "display_name", nullable = false, length = 255)
    private String displayName;

    // Contact email is never an authentication lookup key.
    @Column(name = "primary_email", columnDefinition = "citext")
    @Nullable
    private String primaryEmail;

    @Column(name = "primary_email_verified_at")
    @Nullable
    private Instant primaryEmailVerifiedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "app_role", nullable = false, length = 16)
    @ColumnDefault("'USER'")
    private AppRole appRole = AppRole.USER;

    @Column(name = "organization_admin", nullable = false)
    @ColumnDefault("false")
    private boolean organizationAdmin;

    /** Changes only through the transition methods below. */
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    @ColumnDefault("'ACTIVE'")
    @Setter(AccessLevel.NONE)
    private Status status = Status.ACTIVE;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private @Nullable Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private @Nullable Instant updatedAt;

    /**
     * Set when the account enters {@link Status#DELETING}. {@code AccountHardDeleteSweeper} then purges the account's
     * personal and auth child rows and flips the row to {@link Status#DELETED}.
     */
    @Column(name = "deleted_at")
    @Nullable
    @Setter(AccessLevel.NONE)
    private Instant deletedAt;

    @Column(name = "passkey_user_handle", length = 64, unique = true)
    @Nullable
    private String passkeyUserHandle;

    @Column(nullable = false)
    @ColumnDefault("false")
    private boolean passkeyProtectionEnabled;

    @Column(nullable = false)
    @ColumnDefault("false")
    private boolean passkeyRecoveryRequired;

    /**
     * What the person answered about public activity pages. The pages are removed, so nothing changes it. The personal
     * data export shows it while it is stored.
     */
    @Column(name = "public_activity_visible", nullable = false)
    @ColumnDefault("false")
    private boolean publicActivityVisible;

    @Enumerated(EnumType.STRING)
    @Column(name = "ai_choice", length = 24)
    private @Nullable AiChoice aiChoice;

    @Column(name = "ai_choice_at")
    private @Nullable Instant aiChoiceAt;

    /**
     * The version of the wording that the person saw when they made {@link #aiChoice}. {@code null} for a choice from
     * before Hephaestus recorded it.
     */
    @Column(name = "ai_choice_wording", length = 32)
    private @Nullable String aiChoiceWording;

    /**
     * When the person confirmed that their AI choice also covers personal conversations, which have no workspace.
     * {@code null} until they confirm, and cleared by any later write of the choice without a new confirmation.
     */
    @Column(name = "ai_personal_scope_at")
    private @Nullable Instant aiPersonalScopeAt;

    /**
     * When the person last saved or declined the first agreement card. {@code null} until then, so the conversation
     * offers the card once; the person opens it again from Our work.
     */
    @Column(name = "first_agreement_answered_at")
    private @Nullable Instant firstAgreementAnsweredAt;

    /**
     * The {@code restored_at} of the instance that the person dismissed the restore notice for. A later restore has a
     * later time, so it shows the notice again.
     */
    @Column(name = "restore_notice_dismissed_at")
    private @Nullable Instant restoreNoticeDismissedAt;

    @Column(name = "feedback_delivery_enabled", nullable = false)
    @ColumnDefault("true")
    private boolean feedbackDeliveryEnabled = true;

    /**
     * IANA time zone the developer's own week runs in, for example {@code Europe/Berlin}, as the developer chose it
     * in Settings; {@code null} means {@link
     * de.tum.cit.aet.hephaestus.accounts.identities.people.People#DEFAULT_TIME_ZONE}.
     */
    @Column(name = "time_zone", length = 64)
    @Nullable
    private String timeZone;

    /**
     * The person's authorization generation (ADR 0134). Only the database writes it, when the status leaves
     * {@link Status#ACTIVE}; a flush never writes it, so it cannot put back an older value. A boundary reads it fresh
     * through {@code AccountGenerations}.
     */
    @Column(name = "authority_generation", nullable = false, insertable = false, updatable = false)
    @ColumnDefault("0")
    @Setter(AccessLevel.NONE)
    private long authorityGeneration;

    @Version
    @Column(nullable = false)
    @ColumnDefault("0")
    private @Nullable Long version;

    public Account(String displayName) {
        this.displayName = displayName;
    }

    /** A person a roster names who has not signed in yet. */
    public static Account unclaimed(String displayName) {
        var account = new Account(displayName);
        account.status = Status.UNCLAIMED;
        return account;
    }

    /** The person's first verified sign-in takes the account over. */
    public void claim() {
        require(Status.UNCLAIMED);
        moveTo(Status.ACTIVE);
    }

    public void block() {
        require(Status.ACTIVE);
        moveTo(Status.BLOCKED);
    }

    /**
     * Back to where the block found the account. A restore recovery also blocks an account that nobody has signed in to
     * yet, and that one must stay open for the person's first sign-in or link.
     */
    public void unblock(boolean neverClaimed) {
        require(Status.BLOCKED);
        moveTo(neverClaimed ? Status.UNCLAIMED : Status.ACTIVE);
    }

    /** Sessions end and sign-in stops now; the purge erases the rest. */
    public void startDeletion(Instant at) {
        moveTo(Status.DELETING);
        this.deletedAt = at;
    }

    /** The purge has erased the account. A repeated purge finds it deleted already. */
    public void markDeleted() {
        if (status == Status.DELETED) {
            return;
        }
        moveTo(Status.DELETED);
    }

    private void require(Status expected) {
        if (status != expected) {
            throw new IllegalStateException("The account is " + status + ", not " + expected);
        }
    }

    private void moveTo(Status next) {
        if (!status.canTransitionTo(next)) {
            throw new IllegalStateException("An account cannot move from " + status + " to " + next);
        }
        status = next;
    }

    public enum AppRole {
        USER,
        APP_ADMIN,
    }

    /** The trigger {@code guard_account} keeps a deletion moving forward in the database too. */
    @NamedInterface("auth-types")
    @OpenWireCode
    public enum Status implements Lifecycle<Status> {
        UNCLAIMED,
        ACTIVE,
        /** An instance admin blocked the account: sessions are revoked and sign-in is refused until an unblock. */
        BLOCKED,
        /** Sessions are revoked and login blocked immediately; erasure follows once the deletion commits. */
        DELETING,
        DELETED;

        private static final Map<Status, Set<Status>> LEGAL = Map.of(
                UNCLAIMED, Set.of(ACTIVE, BLOCKED, DELETING),
                ACTIVE, Set.of(BLOCKED, DELETING),
                BLOCKED, Set.of(ACTIVE, UNCLAIMED, DELETING),
                DELETING, Set.of(DELETED),
                DELETED, Set.of());

        @Override
        public boolean canTransitionTo(Status next) {
            return Objects.requireNonNull(LEGAL.get(this)).contains(next);
        }
    }
}
