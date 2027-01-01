package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.hibernate.validator.constraints.UniqueElements;
import org.springframework.modulith.NamedInterface;

/** One test of each version on the saved work. */
@NamedInterface(name = "review", propagate = false)
public record ComparisonRequestDTO(
        @NotNull UUID caseRef,

        @NotNull @Size(min = 1, max = 2) @UniqueElements
        List<@NotNull @Pattern(regexp = "[1-9][0-9]{0,18}") String> practiceVersionIds) {
    List<Long> versions() {
        try {
            return practiceVersionIds.stream().map(Long::valueOf).toList();
        } catch (NumberFormatException invalid) {
            throw new InvalidInputException("Choose a valid practice version.", invalid);
        }
    }
}
