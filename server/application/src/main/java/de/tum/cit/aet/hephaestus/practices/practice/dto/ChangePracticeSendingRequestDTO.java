package de.tum.cit.aet.hephaestus.practices.practice.dto;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.jspecify.annotations.Nullable;

public record ChangePracticeSendingRequestDTO(
        @NotNull @Size(min = 1, max = 64) String settingsEtag,
        @NotNull @Size(min = 1, max = 250) List<@Valid @NotNull Change> changes) {
    public record Change(
            @NotNull @Pattern(regexp = "^[1-9][0-9]{0,18}$") String practiceId,
            @Nullable @Size(max = 200) String groupSlug,
            @Valid @NotNull Settings expected,
            @Valid @NotNull Settings next) {}

    public record Settings(
            @Nullable FeedbackMode mode,
            @NotNull Boolean workCopyEnabled,
            @NotNull Boolean decided) {}
}
