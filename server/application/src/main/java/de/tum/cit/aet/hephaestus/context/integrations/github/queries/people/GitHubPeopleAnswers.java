package de.tum.cit.aet.hephaestus.context.integrations.github.queries.people;

import de.tum.cit.aet.hephaestus.context.queries.people.PersonDTO;
import de.tum.cit.aet.hephaestus.context.queries.people.ToolRoleDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** The answers of GitHub's own addresses, each with only what the caller may see. */
public final class GitHubPeopleAnswers {
    private GitHubPeopleAnswers() {}

    public record GitHubOrganizationDTO(
            @NonNull String id,
            @NonNull String name,

            @NonNull @Schema(description = "The name in GitHub addresses")
            String login,

            @NonNull @Schema(description = "The host of the GitHub server, such as github.com")
            String server,

            @Nullable String url,
            @Nullable String avatarUrl,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Whether you can see who is in it")
            boolean membersVisible) {}

    public record GitHubTeamDTO(
            @NonNull String id,
            @NonNull String name,

            @Nullable @Schema(description = "Absent if you cannot see the organization")
            String organizationId,

            @Nullable @Schema(description = "The team that contains this one, if you can see it")
            String parentTeamId,

            @NonNull @Schema(description = "The host of the GitHub server, such as github.com")
            String server,

            @Nullable String url,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Whether you can see who is in it")
            boolean membersVisible,

            @Nullable
            @Schema(description = "Whether an admin hid the team from the members. Only workspace admins get it")
            Boolean hidden) {}

    public record GitHubRepositoryDTO(
            @NonNull String id,
            @NonNull String name,

            @Nullable @Schema(description = "Absent if you cannot see the organization")
            String organizationId,

            @NonNull @Schema(description = "The teams that have this repository, only those that you can see")
            List<String> teamIds,

            @NonNull @Schema(description = "The host of the GitHub server, such as github.com")
            String server,

            @Nullable String url,

            @Nullable @Schema(description = "When Hephaestus last read its work; absent if it did not yet")
            Instant updatedAt,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "Whether Hephaestus read all work of it once")
            boolean complete) {}

    public record GitHubAccessDTO(
            @NonNull PersonDTO person, @NonNull List<GitHubPermissionDTO> permissions) {}

    public record GitHubPermissionDTO(
            @NonNull String accountKey,
            @Nullable ToolRoleDTO permission,

            @Nullable @Schema(description = "A team that gives this account access, if known and visible")
            String throughTeamId) {}

    public record GitHubMemberDTO(
            @NonNull PersonDTO person,

            @NonNull @Schema(description = "One for each account of the person in this organization or team")
            List<GitHubAccountRoleDTO> memberships) {}

    public record GitHubAccountRoleDTO(
            @NonNull String accountKey,

            @Nullable @Schema(description = "Absent if it is not known")
            ToolRoleDTO role) {}

    @Schema(description = "Where one account of a person is on GitHub, as far as you can see")
    public record GitHubMembershipsDTO(
            @NonNull String personKey,
            @NonNull String accountKey,
            @NonNull List<GitHubMembershipDTO> organizations,
            @NonNull List<GitHubMembershipDTO> teams) {}

    public record GitHubMembershipDTO(
            @NonNull @Schema(description = "The organization or the team")
            String id,

            @Nullable @Schema(description = "Absent if it is not known")
            ToolRoleDTO role) {}
}
