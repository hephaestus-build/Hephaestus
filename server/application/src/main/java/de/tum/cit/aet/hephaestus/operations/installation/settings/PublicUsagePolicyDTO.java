package de.tum.cit.aet.hephaestus.operations.installation.settings;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;

/** The organization admin's view of the public usage page. */
public record PublicUsagePolicyDTO(
        @NonNull @Schema(description = "Whether the page is on.")
        Boolean allowed,

        @NonNull
        @Schema(
                description =
                        "Whether an organization admin chose this. False = the setting of the installation applies.")
        Boolean chosen) {}
