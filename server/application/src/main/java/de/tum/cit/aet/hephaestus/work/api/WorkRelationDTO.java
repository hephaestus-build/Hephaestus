package de.tum.cit.aet.hephaestus.work.api;

import org.jspecify.annotations.NonNull;

public record WorkRelationDTO(
        @NonNull WorkRelationKind kind, @NonNull AdmittedWorkItemDTO item) {
    public enum WorkRelationKind {
        PARENT,
        CHILD,
        CLOSES,
        CLOSED_BY
    }
}
