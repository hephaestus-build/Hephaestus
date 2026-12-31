package de.tum.cit.aet.hephaestus.work.integrations.github.team.membership;

import de.tum.cit.aet.hephaestus.work.integrations.github.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.SQLDelete;
import org.hibernate.jdbc.Expectation;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Persistable;

/**
 * Represents a user's membership in a team with a specific role.
 * <p>
 * Uses a composite key (teamId, userId) via {@link EmbeddedId}.
 * <p>
 * IMPORTANT: This entity implements {@link Persistable} to correctly handle
 * the new vs. existing entity detection for JPA's save operation. Without this,
 * JPA sees the pre-set composite ID and assumes the entity exists, triggering
 * a merge operation that fails with EntityNotFoundException.
 */
@Entity
@Table(name = "team_membership")
// Two writers legitimately delete these rows: the sync's stale removal and the erasure sweep (#6185). An already
// deleted row is not an error. The entity has no version, so no optimistic lock check is skipped.
@SQLDelete(sql = "DELETE FROM team_membership WHERE team_id = ? AND user_id = ?", verify = Expectation.None.class)
@Getter
@Setter
@NoArgsConstructor
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class TeamMembership implements Persistable<TeamMembership.Id> {

    @EmbeddedId
    @EqualsAndHashCode.Include
    private Id id = new Id();

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("teamId")
    @Nullable
    private Team team;

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("userId")
    private User user;

    @Column(length = 32)
    @Enumerated(EnumType.STRING)
    private Role role;

    @Nullable
    private String nativeRole;

    @Nullable
    private String membershipOrigin;

    /** The provider's id of the GitLab group that grants the membership; null where no single group was named. */
    @Nullable
    private Long grantedByGroupId;

    @Nullable
    private Instant expiresAt;

    /**
     * Tracks whether this entity is new (not yet persisted).
     * Used by {@link #isNew()} to help JPA decide between persist vs merge.
     */
    @Transient
    private boolean isNew = true;

    public TeamMembership(Team team, User user, Role role) {
        this.team = team;
        this.user = user;
        this.role = role;
        this.id.setTeamId(team.getId());
        this.id.setUserId(user.getId());
        this.isNew = true;
    }

    /**
     * Returns whether this entity is new (not yet persisted).
     * <p>
     * This is CRITICAL for entities with assigned/composite IDs. Without this,
     * Spring Data JPA's save() method calls merge() for entities with non-null IDs,
     * which fails with EntityNotFoundException if the entity doesn't exist yet.
     *
     * @return true if this is a new entity that needs to be persisted
     */
    @Override
    public boolean isNew() {
        return isNew;
    }

    /**
     * Marks this entity as persisted (not new).
     * Called after the entity is loaded from the database.
     */
    @PostLoad
    @PostPersist
    void markNotNew() {
        this.isNew = false;
    }

    public enum Role {
        MEMBER,
        MAINTAINER,
    }

    @Embeddable
    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    public static class Id implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Nullable
        private Long teamId;

        @Nullable
        private Long userId;
    }
}
