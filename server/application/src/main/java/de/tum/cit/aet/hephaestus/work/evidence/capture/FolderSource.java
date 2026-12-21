package de.tum.cit.aet.hephaestus.work.evidence.capture;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.work.evidence.CapturedSource;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Attribution and digest of a frozen file, independent of reviewed-work readiness facts.
 *
 * @param derivedForScripts true for a file that the capture derived from its source for practice scripts
 *     ({@link CaptureContribution#derivedForScripts}). Absent for every other file, also in a manifest written before
 *     the field existed.
 */
public record FolderSource(
        SourceKind kind,
        CapturedSource file,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Boolean derivedForScripts) {
    public FolderSource {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(file, "file");
        if (Boolean.FALSE.equals(derivedForScripts)) derivedForScripts = null;
    }

    public FolderSource(SourceKind kind, CapturedSource file) {
        this(kind, file, null);
    }

    /** Whether a script may read this file while a review session need not read it and nothing cites it. */
    public boolean forScripts() {
        return Boolean.TRUE.equals(derivedForScripts);
    }
}
