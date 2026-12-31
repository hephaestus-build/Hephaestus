package de.tum.cit.aet.hephaestus.work.integrations.github.repository.collaborator;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.Repository;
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
import jakarta.persistence.Table;
import java.io.Serial;
import java.io.Serializable;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.annotations.SQLDelete;
import org.hibernate.jdbc.Expectation;
import org.jspecify.annotations.Nullable;

@Entity
@Table(name = "repository_collaborator", schema = "github")
// Two writers legitimately delete these rows: the sync's stale removal and the erasure sweep (#6185). An already
// deleted row is not an error. The entity has no version, so no optimistic lock check is skipped.
@SQLDelete(
        sql = "DELETE FROM github.repository_collaborator WHERE repository_id = ? AND user_id = ?",
        verify = Expectation.None.class)
@Getter
@Setter
@NoArgsConstructor
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@ToString
public class RepositoryCollaborator {

    @EmbeddedId
    @EqualsAndHashCode.Include
    private Id id = new Id();

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("repositoryId")
    @ToString.Exclude
    private Repository repository;

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("userId")
    @ToString.Exclude
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(name = "permission", length = 32, nullable = false)
    private Permission permission = Permission.UNKNOWN;

    public RepositoryCollaborator(Repository repository, User user, Permission permission) {
        this.repository = repository;
        this.user = user;
        this.permission = permission == null ? Permission.UNKNOWN : permission;
        this.id.setRepositoryId(repository.getId());
        this.id.setUserId(user.getId());
    }

    /** The provider's current role; an unknown one replaces a known one, which then proves nothing. */
    public void updatePermission(@Nullable Permission permission) {
        this.permission = permission == null ? Permission.UNKNOWN : permission;
    }

    public enum Permission {
        READ,
        TRIAGE,
        WRITE,
        MAINTAIN,
        ADMIN,
        UNKNOWN;

        /**
         * The roles that let a collaborator read a repository's work on {@code provider}. GitLab maps Guest to
         * {@link #READ}, and a Guest cannot read code or merge requests, so GitLab starts at Reporter ({@link #TRIAGE}).
         */
        public static Set<Permission> readingWork(IdentityProviderType provider) {
            return switch (provider) {
                case GITHUB -> EnumSet.of(READ, TRIAGE, WRITE, MAINTAIN, ADMIN);
                case GITLAB -> EnumSet.of(TRIAGE, WRITE, MAINTAIN, ADMIN);
                default -> EnumSet.noneOf(Permission.class);
            };
        }

        public static Permission fromGitHubValue(@Nullable String value) {
            if (value == null || value.isBlank()) {
                return UNKNOWN;
            }
            return switch (value.toLowerCase(Locale.ROOT)) {
                case "read", "pull" -> READ;
                case "triage" -> TRIAGE;
                case "write", "push" -> WRITE;
                case "maintain" -> MAINTAIN;
                case "admin" -> ADMIN;
                default -> UNKNOWN;
            };
        }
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

        @Column(name = "repository_id", nullable = false)
        private Long repositoryId;

        @Column(name = "user_id", nullable = false)
        private Long userId;
    }
}
