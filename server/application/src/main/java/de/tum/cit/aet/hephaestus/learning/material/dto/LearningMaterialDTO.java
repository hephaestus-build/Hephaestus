package de.tum.cit.aet.hephaestus.learning.material.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningKind;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningRefDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record LearningMaterialDTO(
        String key,
        LearningKind kind,
        String name,
        String summary,

        @Schema(description = "The competencies in use that this material explains. Empty: list it under Other")
        List<LearningRefDTO> competencies) {}
