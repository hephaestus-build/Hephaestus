package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import java.time.Instant;
import org.jspecify.annotations.NonNull;

public record ActivityWeekDTO(
        @NonNull Instant start,
        @NonNull ActivityCountsDTO counts,
        @NonNull ActivityBreakdownDTO breakdown) {}
