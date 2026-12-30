package de.tum.cit.aet.hephaestus.work.people;

import de.tum.cit.aet.hephaestus.accounts.auth.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "A workspace member with the accounts they linked, or an account in a tool that no member linked")
public record PersonDTO(
        @NonNull @Schema(description = "Stable for one person. Actors in work and activity carry the same key")
        String key,

        @NonNull @Schema(description = "The member's name, else the name or handle of the account. It can be empty")
        String name,

        @Nullable String avatarUrl,

        @Nullable @Schema(description = "Absent if no current member linked this account")
        AccountRefDTO member,

        @Nullable
        @Schema(
                description =
                        "The member's role in this workspace. Only workspace admins get it. Absent without a member")
        WorkspaceRole workspaceRole,

        @NonNull List<PersonAccountDTO> accounts) {

    PersonDTO withWorkspaceRole(@Nullable WorkspaceRole role) {
        return new PersonDTO(key, name, avatarUrl, member, role, accounts);
    }

    public record PersonAccountDTO(
            @NonNull String key,
            ProviderReference.@NonNull Visible reference,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean automated,

            @NonNull
            @Schema(description = "Memberships that you can see. An empty list does not say that there are none")
            List<PersonPlaceDTO> places) {}

    public record PersonPlaceDTO(
            @NonNull String placeKey,

            @Nullable @Schema(description = "A role code of the place's kind; absent if it is not known")
            String role,

            PlaceReader.@Nullable MembershipOrigin origin,

            @Nullable @Schema(description = "Key of the place that gives the membership; absent if it is not known")
            String grantedBy,

            @Nullable Instant expiresAt) {}
}
