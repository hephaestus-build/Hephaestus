package de.tum.cit.aet.hephaestus.context.integrations.gitlab.queries.people;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader.MembershipOrigin;
import de.tum.cit.aet.hephaestus.context.queries.people.PersonDTO;
import de.tum.cit.aet.hephaestus.context.queries.people.ToolRoleDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** The answers of GitLab's own addresses, each with only what the caller may see. */
public final class GitLabPeopleAnswers {
    private GitLabPeopleAnswers() {}

    public record WorkspaceGitLabGroupDTO(
            @NonNull String id,
            @NonNull String name,

            @NonNull @Schema(description = "The full path on the server")
            String path,

            @Nullable @Schema(description = "The group that contains this subgroup, if you can see it")
            String parentGroupId,

            @NonNull @Schema(description = "The host of the GitLab server, such as gitlab.com")
            String server,

            @Nullable String url,
            @Nullable String avatarUrl,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Whether you can see who is in it")
            boolean membersVisible,

            @Nullable
            @Schema(description = "Whether an admin hid the group from the members. Only workspace admins get it")
            Boolean hidden) {}

    public record WorkspaceGitLabProjectDTO(
            @NonNull String id,
            @NonNull String name,

            @NonNull @Schema(description = "The full path on the server")
            String path,

            @Nullable @Schema(description = "Absent if you cannot see the group")
            String groupId,

            @NonNull @Schema(description = "The host of the GitLab server, such as gitlab.com")
            String server,

            @Nullable String url,

            @Nullable @Schema(description = "When Hephaestus last read its work; absent if it did not yet")
            Instant updatedAt,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "Whether Hephaestus read all work of it once")
            boolean complete) {}

    public record GitLabMemberDTO(
            @NonNull PersonDTO person,

            @NonNull @Schema(description = "The memberships of the accounts of this person in the group or project")
            List<GitLabAccountRoleDTO> memberships) {}

    public record GitLabAccountRoleDTO(
            @NonNull String accountKey,

            @Nullable @Schema(description = "Absent if it is not known")
            ToolRoleDTO role,

            @Nullable
            @Schema(description = "How the account joined the group or project; absent if GitLab did not say it")
            MembershipOrigin origin,

            @Nullable @Schema(description = "The group that gives the membership; absent if you cannot see it")
            String fromGroupId,

            @Nullable @Schema(description = "When GitLab ends the membership")
            Instant expiresAt) {}

    @Schema(
            description = "Where one account of a person is on GitLab, as far as you can see. A group that the account"
                    + " is in only because it is in a group above is left out")
    public record GitLabMembershipsDTO(
            @NonNull String personKey,
            @NonNull String accountKey,
            @NonNull List<GitLabMembershipDTO> groups) {}

    public record GitLabMembershipDTO(
            @NonNull @Schema(description = "The group") String id,

            @Nullable @Schema(description = "Absent if it is not known")
            ToolRoleDTO role,

            @Nullable
            @Schema(description = "How the account joined the group or project; absent if GitLab did not say it")
            MembershipOrigin origin,

            @Nullable @Schema(description = "The group that gives the membership; absent if you cannot see it")
            String fromGroupId,

            @Nullable @Schema(description = "When GitLab ends the membership")
            Instant expiresAt) {}
}
