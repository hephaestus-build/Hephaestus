package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Response POJO for GitLab Group Member GraphQL queries.
 * <p>
 * Maps to the {@code groupMembers.nodes} field returned by the {@code GetGroupMembers} query.
 *
 * @param user        the member user data
 * @param accessLevel the member's access level in the group
 * @param group       the group that grants the membership
 * @param expiresAt   when the membership ends (nullable)
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GitLabGroupMemberResponse(
        @Nullable GitLabMemberUser user,
        @Nullable GitLabAccessLevel accessLevel,
        @Nullable GitLabGrantingGroup group,
        @Nullable String expiresAt) {

    /** The group whose member list holds the entry; GitLab leaves it out when the token cannot read the group. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GitLabGrantingGroup(@Nullable String id) {}

    /**
     * Every way into a group: its own members, those it inherits from its ancestors and the members of groups invited to
     * it. {@code DESCENDANTS} is excluded: a subgroup member is no member of the group. These are the relations of REST
     * {@code GET /groups/:id/members/all}, which reads the same {@code GroupMembersFinder} (GitLab 17.0 to 18.4) and
     * caps an invited group's members at the invitation's access.
     */
    public static final List<String> RELATIONS = List.of("DIRECT", "INHERITED", "SHARED_FROM_GROUPS");

    /** What a group gives itself, without what it inherits from its ancestors. */
    public static final List<String> OWN_RELATIONS = List.of("DIRECT", "SHARED_FROM_GROUPS");

    /** GitLab's id of {@link #group}, or null when GitLab does not name it. */
    public @Nullable Long grantingGroupId() {
        return group == null || group.id() == null ? null : GitLabSyncConstants.extractNumericId(group.id());
    }

    /**
     * User data from a group membership node.
     *
     * @param id        GitLab Global ID (e.g., {@code gid://gitlab/User/42})
     * @param username  the user's login name
     * @param name      the user's display name (nullable)
     * @param avatarUrl the user's avatar URL (nullable)
     * @param webUrl    the user's profile URL (nullable)
     * @param bot       GitLab's statement that the account is a bot, or {@code null} when the read did not carry it
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GitLabMemberUser(
            String id,
            String username,
            @Nullable String name,
            @Nullable String avatarUrl,
            @Nullable String webUrl,
            @Nullable Boolean bot) {}

    /**
     * Access level for a group member.
     * <p>
     * GitLab access levels: MINIMAL_ACCESS(5), GUEST(10), PLANNER(15), REPORTER(20),
     * DEVELOPER(30), MAINTAINER(40), OWNER(50).
     *
     * @param stringValue  human-readable access level (e.g., "DEVELOPER")
     * @param integerValue numeric access level (e.g., 30)
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GitLabAccessLevel(
            @Nullable String stringValue, @Nullable Integer integerValue) {}

    /**
     * Whether this entry is an invitation sent to an e-mail address and not yet accepted. Unlike REST {@code
     * /members/all}, GraphQL lists these, with no user. It grants nobody access, so a listing that holds one is still
     * complete. A user GitLab could not resolve comes with an error, which makes the page unreadable instead.
     */
    public boolean isPendingInvitation() {
        return user == null;
    }
}
