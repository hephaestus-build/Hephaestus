package de.tum.cit.aet.hephaestus.context.queries.people;

import de.tum.cit.aet.hephaestus.accounts.identities.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.RoleSource;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface("people")
@Schema(description = "A workspace member with the accounts they linked, or an account in a tool that no member linked")
public record PersonDTO(
        @NonNull @Schema(description = "Stable for one person. Actors in work and activity carry the same key")
        String key,

        @NonNull @Schema(description = "The member's name, else the name or handle of the account. It can be empty")
        String name,

        @Nullable String avatarUrl,

        @Nullable
        @Schema(
                description =
                        "The member who linked these accounts. Workspace admins also get it for a person who left."
                                + " Absent if no member linked them")
        AccountRefDTO member,

        @Nullable @Schema(description = "The person's place in this workspace. Only workspace admins get it")
        PersonMembershipDTO membership,

        @Nullable @Schema(description = "True if an admin hid this person. Only workspace admins get it")
        Boolean hidden,

        @NonNull List<PersonAccountDTO> accounts,

        @Nullable
        @Schema(
                description =
                        "Whether this person linked an account in each connected tool. Only they and workspace admins"
                                + " get it, and only for a current member. Absent if it is not told")
        List<PersonLinkDTO> links) {

    PersonDTO withLinks(List<PersonLinkDTO> told) {
        return new PersonDTO(key, name, avatarUrl, member, membership, hidden, accounts, told);
    }

    boolean left() {
        return membership != null && membership.leftAt() != null;
    }

    boolean isHidden() {
        return Boolean.TRUE.equals(hidden);
    }

    public record PersonMembershipDTO(
            @NonNull WorkspaceRole role,

            @NonNull
            @Schema(
                    description =
                            "PROVIDER while the connected tool decides the role at each sync, PERSON after somebody"
                                    + " set it here. An owner role is always PERSON")
            RoleSource roleSource,

            @NonNull Instant joinedAt,

            @Nullable @Schema(description = "When the membership ended; absent for a current member")
            Instant leftAt) {}

    /** Who says that an account is automated. */
    public enum AutomatedBy {
        TOOL,
        /** An admin of the workspace, who can also take it back. */
        ADMIN
    }

    public record PersonAccountDTO(
            @NonNull String key,
            ProviderReference.@NonNull Visible reference,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean automated,

            @Nullable
            @Schema(
                    description =
                            "Who says that the account is automated. Only workspace admins get it. An admin can take"
                                    + " back only ADMIN")
            AutomatedBy automatedBy) {}
}
