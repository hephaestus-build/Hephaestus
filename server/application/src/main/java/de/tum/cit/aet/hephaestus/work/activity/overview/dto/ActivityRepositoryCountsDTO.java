package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import org.jspecify.annotations.NonNull;

public record ActivityRepositoryCountsDTO(
        @NonNull ActivityRepositoryDTO repository,
        @NonNull ActivityCountsDTO counts,
        @NonNull ActivityBreakdownDTO breakdown) {}
