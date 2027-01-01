package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.adapter;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.FigJamSectionDTO.Bounds;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SnapshotBoard;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** What the page of a board shows of a {@code figma-selection/1} document, which only its sender opens. */
public final class SubmittedBoard {
    private SubmittedBoard() {}

    /** How much a board holds. */
    public record Size(int sections, int stickies) {}

    public static Size size(byte[] normalized) {
        int sections = 0;
        int stickies = 0;
        for (var element : FigmaSelectionIndexer.checked(normalized).root().path("elements")) {
            var kind = element.path("kind").stringValue();
            if ("section".equals(kind)) sections++;
            if ("sticky".equals(kind)) stickies++;
        }
        return new Size(sections, stickies);
    }

    /** What only the sender sees of an element. The plugin sends no box for a table, a cell or a connector. */
    public record Look(
            @Nullable Bounds bounds,
            @Nullable String color,
            @Nullable String author) {}

    /** The whole board, with a look for each element by its id. */
    public record Layout(SnapshotBoard board, Map<String, Look> looks) {}

    public static Layout layout(byte[] normalized) {
        var checked = FigmaSelectionIndexer.checked(normalized);
        var elements = checked.root().path("elements");
        return new Layout(FigmaBoard.of(elements, checked.index().limitations()), FigJamLayout.looks(elements));
    }
}
