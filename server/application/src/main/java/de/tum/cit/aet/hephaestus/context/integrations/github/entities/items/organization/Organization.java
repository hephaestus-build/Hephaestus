package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization;

import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Represents an organizational grouping entity from a Git provider.
 * <p>
 * Maps to: GitHub Organization, GitLab Group (including nested groups).
 * Provider-scoped by {@code (server_id, native_id)} unique constraint.
 */
@Entity
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@Table(
        name = "organization",
        schema = "github",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uq_organization_provider_native_id",
                    columnNames = {"server_id", "native_id"}),
            @UniqueConstraint(
                    name = "uq_organization_provider_login",
                    columnNames = {"server_id", "login"}),
        })
public class Organization extends GitHubEntity {

    /** GitHub's id. */
    @Column(name = "native_id", nullable = false)
    private Long nativeId;

    /**
     * Provider-scoped human-readable identifier.
     * <p>
     * GitHub: flat organization login (e.g., {@code "ls1intum"}).
     * GitLab: full group path, may include slashes (e.g., {@code "org/team"}).
     */
    @Column(name = "login", nullable = false)
    private String login;

    private String name;

    @Column(name = "avatar_url")
    private @Nullable String avatarUrl;

    @NonNull
    @Column(name = "html_url")
    private String htmlUrl;

    /**
     * Timestamp of the last successful sync for this organization from the Git provider.
     */
    private Instant lastSyncAt;
}
