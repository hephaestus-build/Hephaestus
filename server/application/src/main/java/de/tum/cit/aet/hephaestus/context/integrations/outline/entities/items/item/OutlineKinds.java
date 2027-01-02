package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventUse;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Person;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Declared;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Help;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Kind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.StateUse;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Words;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What Outline has and what its reader gives. The manifest of the tool declares the same. */
public final class OutlineKinds {
    private static final Map<EventType, EventUse> EVENTS = Map.of(
            EventType.PUBLISHED, EventUse.once("Published"),
            EventType.NEW_VERSION, EventUse.once("Content changed"),
            EventType.ARCHIVED, EventUse.once("Archived"));
    private static final List<StateUse> STATES =
            List.of(StateUse.open("unresolved", "Unresolved comments", StateUse.WaitsFor.AUTHOR));
    public static final Map<String, Kind> KINDS = Map.of(
            ItemKind.DOCUMENT,
            new Kind(
                    "document",
                    new Words("document", "documents"),
                    new Help(
                            "An Outline collection contains documents. Read the current text and check the comments before answering. A saved revision is a version of the document.",
                            "Find words in the title or text, or part of a collection name you can see. Leave the filter empty to list documents.",
                            List.of("Comments", "Previous revisions", "Attachments")),
                    Map.of(
                            PartType.TEXT,
                            Declared.text("The Markdown text at this revision."),
                            PartType.COMMENT,
                            Declared.text(
                                            "One comment or reply. A comment on a passage is about those words of the text.")
                                    .own()
                                    .written(),
                            PartType.ATTACHMENT,
                            new Declared(
                                    "One image or file that the text refers to, by its ID at this revision.",
                                    Set.of(),
                                    false,
                                    false)),
                    Map.of(
                            "links",
                            "Follow document links. In the other direction, find documents that link here.",
                            "parent",
                            "Find the parent document, or child documents in the other direction."),
                    EVENTS,
                    Set.of(
                            EventType.EDITED,
                            EventType.REMOVED,
                            EventType.COMMENT_ADDED,
                            EventType.COMMENT_EDITED,
                            EventType.COMMENT_REMOVED),
                    Set.of(Person.AUTHOR),
                    STATES));

    private OutlineKinds() {}
}
