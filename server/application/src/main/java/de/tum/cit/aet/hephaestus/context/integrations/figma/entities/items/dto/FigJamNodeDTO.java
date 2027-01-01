package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.dto;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.FigJamSectionDTO.Bounds;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SnapshotBoard.EndKind;
import io.swagger.v3.oas.annotations.media.DiscriminatorMapping;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(
        name = "FigJamNode",
        description = "One element of a submitted board. Its parent is a section that comes before it",
        oneOf = {
            FigJamNodeDTO.Section.class,
            FigJamNodeDTO.Note.class,
            FigJamNodeDTO.Table.class,
            FigJamNodeDTO.Connector.class
        },
        discriminatorProperty = "kind",
        discriminatorMapping = {
            @DiscriminatorMapping(value = "SECTION", schema = FigJamNodeDTO.Section.class),
            @DiscriminatorMapping(value = "NOTE", schema = FigJamNodeDTO.Note.class),
            @DiscriminatorMapping(value = "TABLE", schema = FigJamNodeDTO.Table.class),
            @DiscriminatorMapping(value = "CONNECTOR", schema = FigJamNodeDTO.Connector.class)
        })
public sealed interface FigJamNodeDTO {
    String kind();

    @Schema(name = "FigJamSectionNode")
    record Section(
            @NonNull @Schema(allowableValues = "SECTION") String kind,
            @NonNull String id,
            @Nullable String parentId,
            @NonNull String name,
            @Nullable Bounds bounds)
            implements FigJamNodeDTO {}

    @Schema(name = "FigJamNoteNode")
    record Note(
            @NonNull @Schema(allowableValues = "NOTE") String kind,
            @NonNull String id,
            @Nullable String parentId,

            @NonNull @Schema(allowableValues = {"sticky", "shape", "text"})
            String form,

            @NonNull String text,
            @Nullable String color,

            @Nullable @Schema(description = "The name on the note, if the board shows it")
            String authorName,

            @Nullable @Schema(description = "The table cell that the note lies on, if it is exactly one")
            String cellId,

            @Nullable Bounds bounds)
            implements FigJamNodeDTO {}

    @Schema(name = "FigJamTableNode", description = "A table. The plugin does not say where it lies")
    record Table(
            @NonNull @Schema(allowableValues = "TABLE") String kind,
            @NonNull String id,
            @Nullable String parentId,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int rows,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int columns,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean headerRow,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean headerColumn,

            @NonNull @Schema(description = "The submitted cells. A position without one was left out")
            List<Cell> cells)
            implements FigJamNodeDTO {}

    @Schema(name = "FigJamCell")
    record Cell(
            @NonNull String id,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "From 0")
            int row,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "From 0")
            int column,

            @NonNull String text) {}

    @Schema(name = "FigJamConnectorNode")
    record Connector(
            @NonNull @Schema(allowableValues = "CONNECTOR") String kind,
            @NonNull String id,
            @Nullable String parentId,
            @NonNull String text,
            @NonNull End from,
            @NonNull End to)
            implements FigJamNodeDTO {}

    @Schema(
            name = "FigJamConnectorEnd",
            description = "Where a connector ends: at an element, at nothing, or at something that was not submitted")
    record End(
            @NonNull EndKind kind,

            @Nullable @Schema(description = "The element; present only for ELEMENT")
            String elementId) {}
}
