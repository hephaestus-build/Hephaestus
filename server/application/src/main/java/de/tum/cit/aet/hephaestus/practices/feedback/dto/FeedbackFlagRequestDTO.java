package de.tum.cit.aet.hephaestus.practices.feedback.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record FeedbackFlagRequestDTO(
        @Nullable @Size(max = 2000) String note,
        @NonNull @NotNull List<@NotNull @Pattern(regexp = "^[1-9][0-9]*$") String> readerIds) {}
