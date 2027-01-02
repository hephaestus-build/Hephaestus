package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.DirectMessage;
import de.tum.cit.aet.hephaestus.mentoring.conversations.DirectMessages;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
public class PersonalMessageIntake implements DirectMessages {
    private final PersonalMessagePlaces places;
    private final PersonalSessionOperations operations;

    /** A retry uses the same place and revision even when the previous session call lost its response. */
    @Override
    public void receive(DirectMessage delivery) {
        var place = places.remember(delivery).orElse(null);
        if (place == null) return;
        var source = delivery.source();
        var fact = source.event();
        var id = place.id().toString();
        var surface = operations
                .input("tool")
                .put("place", id)
                .put(
                        "conversation",
                        PersonalMessagePlaces.conversation(delivery.workspaceId(), delivery.team())
                                .toString());
        var at = fact.occurredAt().orElse(source.cause().at());
        var revision = place.removed() ? "deleted" : place.revision();
        ObjectNode input;
        if (fact.type().equals(EventType.COMMENT_ADDED)) {
            input = operations.said(
                    place.account(), "main", surface, id, at, delivery.input().text());
            var message = input.withObject("message").put("revision", revision);
            if (delivery.input().unreadFile()) message.put("unreadFile", true);
        } else {
            input = operations.input("edited").put("nativeId", id).put("revision", revision);
            input.set("surface", surface);
            input.put("text", place.removed() ? null : delivery.input().text());
        }
        operations.submit(delivery.workspaceId(), place.account(), "direct:" + id + "/" + revision, at, input);
    }
}
