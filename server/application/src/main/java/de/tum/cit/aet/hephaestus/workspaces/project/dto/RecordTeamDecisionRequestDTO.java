package de.tum.cit.aet.hephaestus.workspaces.project.dto;

import de.tum.cit.aet.hephaestus.platform.web.OwnWords;
import de.tum.cit.aet.hephaestus.workspaces.project.TeamDecision;
import de.tum.cit.aet.hephaestus.workspaces.project.TeamDecisionState;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.annotation.JsonDeserialize;

@Schema(
        description = "A member's decision about one problem of the team's work. The note is the member's own words,"
                + " and the server stores it as sent. The server reads the version and the practice from the problem")
public record RecordTeamDecisionRequestDTO(
        @Schema(description = "The problem that the decision is about") @NonNull @NotNull
        UUID problemId,

        @NonNull @NotNull TeamDecisionState state,

        @Schema(description = "The member's own words. Leave it out for no note")
        @Size(max = TeamDecision.MAX_NOTE_LENGTH, message = "Write at most 2000 characters.")
        @Pattern(regexp = "[\\s\\S]*\\S[\\s\\S]*", message = "Write a note, or leave it out.")
        @OwnWords(message = "Write a note, or leave it out.")
        @JsonDeserialize(using = OwnWords.Text.class)
        @Nullable
        String note,

        @Schema(
                description = "The current decision about this problem, which this one replaces. Leave it out for the"
                        + " first decision about the problem")
        @Nullable
        UUID supersedes) {}
