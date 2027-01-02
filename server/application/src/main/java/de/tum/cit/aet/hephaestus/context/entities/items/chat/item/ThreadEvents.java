package de.tum.cit.aet.hephaestus.context.entities.items.chat.item;

import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventUse;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Person;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Declared;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Help;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Kind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Words;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ThreadEvents {
    public static final ItemKind THREAD = new ItemKind("slack.thread");
    private static final Map<EventType, EventUse> EVENTS =
            Map.of(EventType.SETTLED, new EventUse("Discussion settled", true, true));
    /** What Slack declares of a thread. Its reader is in another module, so the declaration is here for both. */
    public static final Map<String, Kind> KINDS = Map.of(
            THREAD.value(),
            new Kind(
                    "thread",
                    new Words("thread", "threads"),
                    new Help(
                            "Read the opening message and replies in order. Attribute each decision to its author and link to that message.",
                            "Find threads by words in a message.",
                            List.of("File contents")),
                    Map.of(
                            PartType.COMMENT,
                            Declared.text("One message by its Slack timestamp. The first one opens the thread.")
                                    .written(),
                            PartType.ATTACHMENT,
                            new Declared("One shared file by message timestamp and file ID.", Set.of(), true, true)),
                    Map.of("links", "Follow Slack links between threads. Links to other work are on each message."),
                    EVENTS,
                    Set.of(EventType.COMMENT_ADDED, EventType.COMMENT_EDITED, EventType.COMMENT_REMOVED),
                    Set.of(Person.AUTHOR),
                    List.of()));

    public static ItemVersion version(byte[] messages, String lastTs) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(messages);
            digest.update(lastTs.getBytes(StandardCharsets.UTF_8));
            return new ItemVersion(HexFormat.of().formatHex(digest.digest()), null);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required", e);
        }
    }

    private ThreadEvents() {}
}
