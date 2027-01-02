package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import org.jspecify.annotations.Nullable;

@Schema(description = "One change of a project: a pause, a resume, or the choice of the connection that acts")
public record UpdateConnectionProjectRequestDTO(
        @Nullable @Schema(description = "Pause or resume the project. Its work stays")
        Boolean paused,

        @Nullable
        @AssertTrue
        @Schema(
                description = "Always true: this connection reviews and writes in the project. To take it back, send it"
                        + " to another connection that reads the project")
        Boolean acting) {

    @JsonIgnore
    @Schema(hidden = true)
    @AssertTrue(message = "Send either paused or acting")
    public boolean isOneChange() {
        return (paused == null) != (acting == null);
    }
}
