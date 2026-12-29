package de.tum.cit.aet.hephaestus.workspaces.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.workspaces.Membership.RoleSource;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record WorkspaceMembershipDTO(
        @NonNull AccountRefDTO account,
        @NonNull WorkspaceRole role,

        @Schema(
                requiredMode = Schema.RequiredMode.NOT_REQUIRED,
                description =
                        "True when the instance admin role gives the reader admin access beyond their workspace membership.")
        boolean elevatedViaInstanceAdmin,

        @Schema(
                description = "Who decided the role: PROVIDER while the organization or group roster sets it at each"
                        + " sync, PERSON after a person set it. An owner role is always PERSON.")
        @NonNull
        RoleSource roleSource,

        @NonNull Instant joinedAt,
        @Nullable Instant leftAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean hidden,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Whether the people part of the workspace review scope can include this member. It says"
                        + " nothing of the member's own settings, which can still stop a review of their work.")
        boolean eligibleForPracticeReview,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Whether the people part of the workspace review scope includes this member: the member"
                        + " is eligible, and the people scope is all eligible members or selects them. The repository"
                        + " part of the scope still decides which of their repository work is reviewed. It says nothing"
                        + " of the member's own settings.")
        boolean inReviewScope,

        @Schema(
                description = "Whether the member answered the public activity question in this workspace, without"
                        + " the answer. Null unless the reader is a workspace admin, the workspace publishes"
                        + " public activity, and the member has not left.")
        @Nullable
        Boolean publicActivityAnswered,

        @Schema(
                description =
                        "The current member's choice, on the workspace admin list only. A null choice inside the object means the member has not chosen yet.")
        @Nullable
        MemberChoiceDTO aiChoice) {
    public record MemberChoiceDTO(
            @Nullable AiChoice choice, @Nullable Instant chosenAt) {}
}
