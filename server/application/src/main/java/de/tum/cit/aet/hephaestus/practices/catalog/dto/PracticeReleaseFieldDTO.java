package de.tum.cit.aet.hephaestus.practices.catalog.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinitionField;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinitionMerge;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReleaseChoice;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record PracticeReleaseFieldDTO(
        PracticeDefinitionField field,
        boolean changedLocally,
        boolean offeredChanged,
        boolean conflict,
        PracticeReleaseChoice suggestion) {
    public static PracticeReleaseFieldDTO of(PracticeDefinitionMerge.FieldChange change) {
        return new PracticeReleaseFieldDTO(
                change.field(),
                change.changedLocally(),
                change.offeredChanged(),
                change.conflict(),
                change.changedLocally() ? PracticeReleaseChoice.CURRENT : PracticeReleaseChoice.OFFERED);
    }
}
