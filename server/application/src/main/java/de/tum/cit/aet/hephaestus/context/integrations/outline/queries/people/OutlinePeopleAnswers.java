package de.tum.cit.aet.hephaestus.context.integrations.outline.queries.people;

import de.tum.cit.aet.hephaestus.context.queries.people.PersonDTO;
import de.tum.cit.aet.hephaestus.context.queries.people.ToolRoleDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** The answers of Outline's own addresses, each with only what the caller may see. */
public final class OutlinePeopleAnswers {
    private OutlinePeopleAnswers() {}

    public record OutlineGroupDTO(
            @NonNull String id,
            @NonNull String name,

            @NonNull @Schema(description = "The host of the Outline server")
            String server) {}

    public record OutlineCollectionMemberDTO(
            @NonNull PersonDTO person,

            @NonNull @Schema(description = "One for each way in which an account of the person can open the collection")
            List<OutlineAccessSourceDTO> accessSources) {}

    @Schema(description = "One way in which an account can open a collection. It explains access and gives none")
    public record OutlineAccessSourceDTO(
            @NonNull String accountKey,

            @Nullable
            @Schema(description = "The group that gives the permission. Absent for a permission of the person's own")
            String groupId,

            @Nullable @Schema(description = "Absent if it is not known")
            ToolRoleDTO permission) {}

    public record OutlineGroupMemberDTO(
            @NonNull PersonDTO person,

            @NonNull @Schema(description = "The accounts of the person that are in the group")
            List<String> accountKeys) {}

    @Schema(description = "Where one account of a person is on Outline, as far as you can see")
    public record OutlineMembershipsDTO(
            @NonNull String personKey,
            @NonNull String accountKey,
            @NonNull List<OutlineCollectionAccessDTO> collections,

            @NonNull @Schema(description = "The groups that the account is in")
            List<String> groupIds) {}

    public record OutlineCollectionAccessDTO(
            @NonNull @Schema(description = "The collection") String id,

            @Nullable
            @Schema(description = "The group that gives the permission. Absent for a permission of the person's own")
            String groupId,

            @Nullable @Schema(description = "Absent if it is not known")
            ToolRoleDTO permission) {}
}
