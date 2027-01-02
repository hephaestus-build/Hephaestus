package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record FigJamSectionDTO(
        @Nullable String title,
        @NonNull List<String> notes,
        @Nullable String id,
        @Nullable Bounds bounds,
        @NonNull List<Element> elements) {
    @Schema(name = "FigJamBoundsDTO")
    public record Bounds(double x, double y, double width, double height) {}

    @Schema(name = "FigJamElementDTO")
    public record Element(
            @NonNull String id,
            @NonNull String kind,
            @NonNull String text,
            @Nullable String authorName,
            @Nullable String color,
            @Nullable Bounds bounds) {}
}
