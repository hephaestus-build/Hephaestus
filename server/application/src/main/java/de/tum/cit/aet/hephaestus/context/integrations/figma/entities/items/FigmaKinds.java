package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventUse;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Person;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Declared;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Help;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Kind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Words;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What the connection of Figma reads. The manifest of the tool declares it with the boards that members send. */
public final class FigmaKinds {
    public static final Map<String, Kind> FILES = Map.of(
            FigmaFileDescriptor.FILE.value(),
            new Kind(
                    "design",
                    new Words("file", "files"),
                    new Help(
                            "A page, a frame, a section, a sticky note and a text are nodes. Open node without a key"
                                    + " for each node of the file, or one node by its key for it and the nodes inside it."
                                    + " Open a node as a picture to see it.",
                            "Find file names and folder IDs. Use folder: followed by an ID for one folder. "
                                    + "Search the file for the text of nodes and comments.",
                            List.of("Figma comments", "Text inside Figma files")),
                    Map.of(
                            PartType.NODE,
                            Declared.text("One node with its words. The field type says what it is. A node is"
                                            + " inside the node around it.")
                                    .with(Location.Form.REGION, Location.Form.TEXT),
                            PartType.COMMENT,
                            Declared.text("A comment. A reply is inside the comment that starts its thread.")
                                    .own()
                                    .written()),
                    Map.of(),
                    Map.of(EventType.NEW_VERSION, EventUse.once("New version")),
                    Set.of(EventType.COMMENT_ADDED),
                    // Figma names who saved a version. That person is the author of the file at this version.
                    Set.of(Person.AUTHOR),
                    List.of()));

    private FigmaKinds() {}
}
