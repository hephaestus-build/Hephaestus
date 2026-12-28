package de.tum.cit.aet.hephaestus.practices.catalog.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.practices.version.ClosedPracticeInput;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinitionField;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReleaseChoice;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.NonNull;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record AcceptPracticeReleaseRequestDTO(
        @NonNull @NotNull Map<PracticeDefinitionField, @NotNull PracticeReleaseChoice> choices,
        @NonNull @NotNull PracticeReleaseChoice workflowChoice,
        @NonNull @NotEmpty List<@NotNull @Valid PracticeReleaseTargetDTO> targets,
        boolean confirmNotTested)
        implements ClosedPracticeInput {
    public AcceptPracticeReleaseRequestDTO {
        choices = Map.copyOf(choices);
        targets = List.copyOf(targets);
    }
}
