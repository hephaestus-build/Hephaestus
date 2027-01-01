package de.tum.cit.aet.hephaestus.organizations.workspaces.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

/**
 * The support resources that apply in one workspace: its own text, or else the instance's.
 *
 * @param text plain text, shown verbatim, whose links the client follows; null when neither is set
 * @param source whose text it is; null when neither is set
 */
public record SupportResourcesDTO(
        @Nullable String text, @Nullable Source source) {
    @Schema(name = "SupportResourcesSource")
    public enum Source {
        WORKSPACE,
        INSTANCE,
    }
}
