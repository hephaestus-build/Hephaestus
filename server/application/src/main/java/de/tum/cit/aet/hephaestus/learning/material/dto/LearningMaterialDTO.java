package de.tum.cit.aet.hephaestus.learning.material.dto;

import de.tum.cit.aet.hephaestus.learning.material.contract.LearningKind;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningRefDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

public record LearningMaterialDTO(
        String key,
        LearningKind kind,
        String name,
        String summary,

        @Schema(description = "The competencies in use that this material explains. Empty: list it under Other")
        List<LearningRefDTO> competencies) {}
