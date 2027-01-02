package de.tum.cit.aet.hephaestus.context.evidence.submission.document;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.SnapshotIndex;
import java.util.ArrayList;
import java.util.List;

/** An element with the lines that it takes in its snapshot's text, which a citation names. */
public record NumberedElement(SnapshotIndex.Element element, int firstLine, int lastLine) {
    /** The elements in the order of the index, numbered without gaps from line 1. */
    public static List<NumberedElement> of(List<SnapshotIndex.Element> elements) {
        var numbered = new ArrayList<NumberedElement>(elements.size());
        int line = 1;
        for (var element : elements) {
            int last = line + element.text().size() - 1;
            numbered.add(new NumberedElement(element, line, last));
            line = last + 1;
        }
        return List.copyOf(numbered);
    }

    public String text() {
        return String.join("\n", element.text());
    }
}
