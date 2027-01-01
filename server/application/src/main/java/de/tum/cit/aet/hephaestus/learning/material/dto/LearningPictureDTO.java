package de.tum.cit.aet.hephaestus.learning.material.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** A drawing of a page. The page shows it with ![description](file-name.svg). */
public record LearningPictureDTO(
        @JsonProperty(required = true) @NotBlank @Size(max = 128) @Pattern(regexp = "^[a-z0-9-]+\\.svg$")
        String fileName,

        @JsonProperty(required = true) @NotBlank @Size(max = 65_536)
        String svg) {}
