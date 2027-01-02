package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.jspecify.annotations.Nullable;

/**
 * Response POJO for GitLab Group GraphQL queries.
 * <p>
 * Maps to the {@code group} field returned by the {@code GetGroup} and
 * {@code GetProject} queries. Uses a simple record instead of generated
 * code because GitLab's schema is large and codegen is not configured.
 *
 * @param id          GitLab Global ID (e.g., {@code gid://gitlab/Group/42})
 * @param fullPath    fully qualified group path (e.g., {@code org/team})
 * @param name        display name (non-null per schema; defensive null-check in processor)
 * @param avatarUrl   group avatar URL (nullable)
 * @param webUrl      web URL for the group (non-null per schema)
 * @param description group description (nullable)
 * @param visibility  visibility level: {@code public}, {@code internal}, or {@code private} (nullable)
 * @param parent      parent group for nested groups (nullable; top-level groups have no parent)
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GitLabGroupResponse(
        @Nullable String id,
        @Nullable String fullPath,
        @Nullable String name,
        @Nullable String avatarUrl,
        @Nullable String webUrl,
        @Nullable String description,
        @Nullable String visibility,
        @Nullable GitLabGroupResponse parent) {}
