package de.tum.cit.aet.hephaestus.work.evidence.capture;

import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import java.util.Objects;

/** A refused folder target contains no source content; the index retains only its typed reason. */
public record WorkspaceRefusal(RefusalTarget target, String id, SourceAbsenceReason reason) {
    public WorkspaceRefusal {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(reason, "reason");
        if (id.isBlank()) throw new IllegalArgumentException("Refusal target must not be blank");
    }
}
