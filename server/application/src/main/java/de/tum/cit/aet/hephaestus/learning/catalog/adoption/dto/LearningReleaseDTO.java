package de.tum.cit.aet.hephaestus.learning.catalog.adoption.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningKind;
import io.swagger.v3.oas.annotations.media.Schema;

/** The catalog has other words for an entry than those that the workspace last took or declined. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record LearningReleaseDTO(
        String key,
        LearningKind kind,

        @Schema(description = "What people read now") ShownTextDTO current,

        @Schema(description = "The words of the catalog that the workspace last took or declined")
        ShownTextDTO base,

        @Schema(description = "What the catalog offers now") ShownTextDTO offered,

        @Schema(description = "The workspace changed the words. Taking the release replaces them")
        boolean changedHere,

        @Schema(description = "An admin has a draft. It stays, also when the release is taken")
        boolean hasDraft,

        @Schema(description = "Send it back with the decision")
        int currentVersion,

        @Schema(description = "Send it back with the decision")
        String offeredTag) {}
