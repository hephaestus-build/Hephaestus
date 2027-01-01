package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationOwned;
import jakarta.persistence.Column;
import jakarta.persistence.ConstraintMode;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;
import jakarta.persistence.Table;
import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;
import java.util.stream.LongStream;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

@Entity
@Table(
        name = "membership",
        indexes = @Index(name = "idx_membership_workspace_account", columnList = "workspace_id,account_id"))
@DynamicUpdate
@Getter
@Setter
@NoArgsConstructor
@EqualsAndHashCode(callSuper = false, onlyExplicitlyIncluded = true)
@ToString
public class Membership extends OrganizationOwned {

    @EmbeddedId
    @EqualsAndHashCode.Include
    private Id id = new Id();

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("workspaceId")
    @JoinColumn(name = "workspace_id", nullable = false, foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
    @ToString.Exclude
    private Workspace workspace;

    @Enumerated(EnumType.STRING)
    @ColumnDefault("'MEMBER'")
    @Column(name = "role", nullable = false, length = 16)
    private WorkspaceRole role = WorkspaceRole.MEMBER;

    /** Who decided {@link #role}: provider sync applies only a {@link RoleSource#PROVIDER} role. */
    @Enumerated(EnumType.STRING)
    @ColumnDefault("'PROVIDER'")
    @Column(name = "role_source", nullable = false, length = 16)
    private RoleSource roleSource = RoleSource.PROVIDER;

    @ColumnDefault("false")
    @Column(name = "hidden", nullable = false)
    private boolean hidden = false;

    @ColumnDefault("false")
    @Column(name = "review_selected", nullable = false)
    private boolean reviewSelected;

    @Column(name = "onboarding_seen_revision")
    private @Nullable Long onboardingSeenRevision;

    /** When the member hid Get started in this workspace; without a value the list shows. */
    @Column(name = "get_started_hidden_at")
    private @Nullable Instant getStartedHiddenAt;

    /**
     * Null if the row holds only {@link #hidden} for a contributor who never was a member. That row grants nothing and
     * is nobody's former membership. The database refuses a current member without this time.
     */
    @Column(name = "joined_at")
    private @Nullable Instant joinedAt = Instant.now();

    @Column(name = "left_at")
    private @Nullable Instant leftAt;

    /**
     * When the member last left, kept when they join again. Null when they never left. The trigger {@code
     * membership_last_left} writes it for each end of a membership, so no other code does.
     */
    @Column(name = "last_left_at", insertable = false, updatable = false)
    @Setter(AccessLevel.NONE)
    private @Nullable Instant lastLeftAt;

    /** The connections that let people join and that listed this person when they were last read. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @ColumnDefault("'{}'::bigint[]")
    @Column(name = "listed_by_connection_ids", nullable = false)
    @Setter(AccessLevel.NONE)
    private long[] listedByConnectionIds = new long[0];

    /** Whether the membership holds without a connection: by an invitation, or because Hephaestus or an admin made it. */
    @ColumnDefault("false")
    @Column(name = "joined_directly", nullable = false)
    private boolean joinedDirectly;

    public boolean isListedBy(long connectionId) {
        return LongStream.of(listedByConnectionIds).anyMatch(id -> id == connectionId);
    }

    void setListedBy(long connectionId, boolean listed) {
        if (listed == isListedBy(connectionId)) return;
        var others = LongStream.of(listedByConnectionIds).filter(id -> id != connectionId);
        listedByConnectionIds = (listed ? LongStream.concat(others, LongStream.of(connectionId)) : others)
                .sorted()
                .toArray();
    }

    /** Whether the membership holds when {@code connectionId} gives it no more. */
    boolean holdsWithout(long connectionId) {
        return joinedDirectly || LongStream.of(listedByConnectionIds).anyMatch(id -> id != connectionId);
    }

    /** The row of a contributor who never was a member, to keep whether an admin hid them. */
    public static Membership ofContributor(Workspace workspace, long accountId) {
        var row = new Membership();
        row.workspace = workspace;
        row.id = new Id(workspace.getId(), accountId);
        row.leftAt = row.joinedAt;
        row.joinedAt = null;
        return row;
    }

    public boolean isNeverJoined() {
        return joinedAt == null;
    }

    /** Ends the membership, or makes it current with {@code null}. A first join starts it now. */
    public void setLeftAt(@Nullable Instant leftAt) {
        if (leftAt == null && joinedAt == null) joinedAt = Instant.now();
        // An invitation does not outlive the membership that it made.
        if (leftAt != null) joinedDirectly = false;
        this.leftAt = leftAt;
    }

    /** An owner role is always a person's decision, so setting it marks the role {@link RoleSource#PERSON}. */
    public void setRole(WorkspaceRole role) {
        this.role = role;
        if (role == WorkspaceRole.OWNER) roleSource = RoleSource.PERSON;
    }

    public boolean isGetStartedHidden() {
        return getStartedHiddenAt != null;
    }

    /** Hiding again keeps the first time. */
    public void setGetStartedHidden(boolean hidden) {
        if (hidden != isGetStartedHidden()) getStartedHiddenAt = hidden ? Instant.now() : null;
    }

    public @Nullable Long getAccountId() {
        return id.getAccountId();
    }

    /** Fields are populated by {@code @MapsId} from the workspace relationship and account id. */
    @Embeddable
    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    @ToString
    public static class Id implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Nullable
        @Column(name = "workspace_id", nullable = false)
        private Long workspaceId;

        @Nullable
        @Column(name = "account_id", nullable = false)
        private Long accountId;
    }

    /**
     * The provider no longer lists the member. The role source returns to the provider, so the person rejoins when
     * the provider lists them again: a role set in Hephaestus does not outlive the membership.
     */
    public void departByProvider(Instant at) {
        setLeftAt(at);
        this.roleSource = RoleSource.PROVIDER;
    }

    /** What {@link MembershipRequest} asks about this row. */
    MembershipRequest.Place place() {
        return MembershipRequest.Place.of(role, roleSource, joinedAt, leftAt);
    }

    /** Takes over what {@link MembershipRequest} answered. An end is written with this time. */
    void become(MembershipRequest.Place place, Instant now) {
        setRoleSource(place.source());
        setRole(place.role());
        setLeftAt(place.standing() == MembershipRequest.Standing.CURRENT ? null : now);
    }

    /**
     * Who decided a member's role. Provider sync sets a PROVIDER role from the organization or group roster and
     * leaves a PERSON role alone. An owner role is always a person's decision.
     */
    public enum RoleSource {
        PROVIDER,
        PERSON
    }

    public enum WorkspaceRole {
        OWNER,
        ADMIN,
        MEMBER;

        /** Declaration order is descending privilege: OWNER, ADMIN, MEMBER. */
        public boolean isAtLeast(WorkspaceRole requiredRole) {
            return compareTo(requiredRole) <= 0;
        }

        public static WorkspaceRole highest(WorkspaceRole first, WorkspaceRole second) {
            return first.compareTo(second) <= 0 ? first : second;
        }
    }
}
