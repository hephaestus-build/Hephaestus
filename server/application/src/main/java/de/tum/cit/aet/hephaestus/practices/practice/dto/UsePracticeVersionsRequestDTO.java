package de.tum.cit.aet.hephaestus.practices.practice.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.jspecify.annotations.NonNull;

@Schema(description = "The versions to use. Either all of them come into use, or none")
public record UsePracticeVersionsRequestDTO(
        @NonNull @NotNull @Size(min = 1, max = MAX_TARGETS) List<@NotNull @Valid PracticeTargetDTO> targets) {
    public static final int MAX_TARGETS = 100;
}
