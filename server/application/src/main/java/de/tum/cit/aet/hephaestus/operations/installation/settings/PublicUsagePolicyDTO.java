package de.tum.cit.aet.hephaestus.operations.installation.settings;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;

/** The instance admin's view of the public usage page. */
public record PublicUsagePolicyDTO(
        @NonNull @Schema(description = "Whether the page is on.")
        Boolean allowed,

        @NonNull
        @Schema(description = "Whether an instance admin chose this. False = the configuration of the server decides.")
        Boolean chosen) {}
