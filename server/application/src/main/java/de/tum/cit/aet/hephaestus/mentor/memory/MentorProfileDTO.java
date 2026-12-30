package de.tum.cit.aet.hephaestus.mentor.memory;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record MentorProfileDTO(
        @NonNull @NotBlank String revision,
        @NonNull @NotNull @Size(max = 16) List<@NotBlank @Size(max = 500) String> developmentAreas,
        @NonNull @NotNull @Size(max = 16) List<@NotBlank @Size(max = 500) String> workPreferences) {

    @JsonAnySetter
    private void rejectUnknown(String field, @Nullable Object value) {
        throw new IllegalArgumentException("Unknown profile field");
    }

    static MentorProfileDTO empty() {
        return new MentorProfileDTO("0", List.of(), List.of());
    }
}
