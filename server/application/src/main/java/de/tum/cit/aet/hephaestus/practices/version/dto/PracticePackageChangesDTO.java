package de.tum.cit.aet.hephaestus.practices.version.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** The package on each side and the paths that differ. A null side uses no package. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record PracticePackageChangesDTO(
        @Nullable PackageRef before,
        @Nullable PackageRef after,
        List<String> added,
        List<String> changed,
        List<String> removed) {
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record PackageRef(String key, @Nullable Integer version, String practiceKey) {}
}
