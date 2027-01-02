package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team;

import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubEntity;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.membership.TeamMembership;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.permission.TeamRepositoryPermission;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

// Each write names only the columns that it changed, so a sync that read a team before another one set its
// organization does not take that organization away again.
@DynamicUpdate
@Entity
@Table(
        name = "team",
        schema = "github",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_team_organization_slug",
                    columnNames = {"organization_id", "slug"}),
            @UniqueConstraint(
                    name = "uq_team_provider_native_id",
                    columnNames = {"server_id", "native_id"}),
        })
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
public class Team extends GitHubEntity {

    /** GitHub's id. */
    @Column(name = "native_id", nullable = false)
    private Long nativeId;

    private String name;

    /**
     * URL-safe unique identifier within the organization.
     * <p>
     * For GitHub: the team slug (e.g., "backend-core").
     * For GitLab: relative path from root group (e.g., "group1/alpha").
     * <p>
     * A label that the provider can give to another team. Find a team by {@code server_id}
     * and {@code native_id}.
     */
    @NonNull
    @Column(length = 512)
    private String slug;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(length = 32)
    @Enumerated(EnumType.STRING)
    private Privacy privacy;

    /**
     * The GitHub organization or the connected GitLab group that the team belongs to, found by its provider ID.
     * Empty while no ID proves one: then no workspace shows the team and no sync removes it, until the sync of its own
     * organization lists it.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "organization_id", foreignKey = @ForeignKey(name = "fk_team_organization"))
    @ToString.Exclude
    @OnDelete(action = OnDeleteAction.CASCADE)
    private @Nullable Organization organization;

    /**
     * Since when the team has no organization: the time of the upgrade that found no proof by ID. A check constraint
     * demands it for each team without an organization. Its retention counts from here and not from the last sync,
     * because no sync could claim the team before that upgrade.
     */
    private @Nullable Instant organizationMissingSince;

    @NonNull
    @Column(length = 512)
    private String htmlUrl;

    private @Nullable Long parentId;

    /**
     * Timestamp of the last successful sync for this team from the Git provider.
     * <p>
     * This is ETL infrastructure used by the sync engine to track when this team
     * was last synchronized via GraphQL. Used to implement sync cooldown logic
     * and detect stale data.
     *
     * @see de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.GitHubTeamSyncService
     */
    private Instant lastSyncAt;

    @OneToMany(mappedBy = "team", cascade = CascadeType.ALL, orphanRemoval = true)
    @ToString.Exclude
    private Set<TeamRepositoryPermission> repoPermissions = new HashSet<>();

    @OneToMany(mappedBy = "team", cascade = CascadeType.REMOVE, orphanRemoval = true)
    @ToString.Exclude
    private Set<TeamMembership> memberships = new HashSet<>();

    public void setOrganization(Organization organization) {
        this.organization = organization;
        this.organizationMissingSince = null;
    }

    /** The present login of the organization, only to show it. */
    public @Nullable String getOrganizationLogin() {
        return organization == null ? null : organization.getLogin();
    }

    public boolean belongsTo(long organizationId) {
        return organization != null && Objects.equals(organization.getId(), organizationId);
    }

    public void addMembership(TeamMembership membership) {
        memberships.add(membership);
        membership.setTeam(this);
    }

    public void removeMembership(TeamMembership membership) {
        memberships.remove(membership);
        membership.setTeam(null);
    }

    public void addRepoPermission(TeamRepositoryPermission permission) {
        repoPermissions.add(permission);
        permission.setTeam(this);
    }

    /**
     * Removes a repository permission from this team and maintains bidirectional consistency.
     *
     * @param permission the permission to remove
     */
    public void removeRepoPermission(TeamRepositoryPermission permission) {
        repoPermissions.remove(permission);
        permission.setTeam(null);
    }

    public void clearAndAddRepoPermissions(Set<TeamRepositoryPermission> fresh) {
        repoPermissions.clear();
        fresh.forEach(this::addRepoPermission);
    }

    /**
     * Clears all memberships from this team.
     * <p>
     * CRITICAL: This method must be called BEFORE deleting the team entity
     * when orphanRemoval=true to avoid TransientObjectException.
     */
    public void clearMemberships() {
        memberships.forEach(m -> m.setTeam(null));
        memberships.clear();
    }

    /**
     * Clears all repository permissions from this team.
     * <p>
     * CRITICAL: This method must be called BEFORE deleting the team entity
     * when orphanRemoval=true to avoid TransientObjectException.
     */
    public void clearRepoPermissions() {
        repoPermissions.forEach(p -> p.setTeam(null));
        repoPermissions.clear();
    }

    /**
     * Team privacy level. Maps directly to GitHub GraphQL TeamPrivacy enum.
     *
     * @see <a href="https://docs.github.com/en/graphql/reference/enums#teamprivacy">GitHub TeamPrivacy</a>
     */
    public enum Privacy {
        /** Only organization members can view or request access. */
        SECRET,
        /** Visible to all members of the organization (GitHub calls this VISIBLE). */
        VISIBLE,
    }
    // Ignored GitHub properties:
    // - nodeId
    // - apiUrl               (API URL for this team)
    // - members_url       (templated URL for member listing)
    // - repositories_url  (templated URL for repos listing)
    // - parent            (if this team has a parent team)
    // - permissions       (maps to our repoPermissions, but scoped to the OAuth user)
    // - members_count     (cached count; we page through listMembers())
    // - repos_count       (cached count; we page through listRepositories())
    // - privacy_level     (older name for privacy)
}
