package de.tum.cit.aet.hephaestus.mentor.conversation.web;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationShownSubjectDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSubjectDTO;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.AdmittedWorkItemDTO;
import de.tum.cit.aet.hephaestus.work.api.AdmittedWorkService;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** What the questions of a conversation are about. The session stores addresses, so each look asks the tools again. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class ConversationSubjects {
    private final AdmittedWorkService work;

    /** The address as the session stores it, if the person may open the item now. */
    ObjectNode asked(long workspace, ConversationSubjectDTO subject) {
        long item;
        try {
            item = Long.parseLong(subject.itemId());
        } catch (NumberFormatException tooLarge) {
            var unavailable = unavailable();
            unavailable.initCause(tooLarge);
            throw unavailable;
        }
        if (work.shown(workspace, PersonAct.fromPrincipal(), List.of(item)).isEmpty()) throw unavailable();
        var address = JsonNodeFactory.instance.objectNode().put("item", subject.itemId());
        String part = subject.part();
        if (part != null) {
            // The id of a file holds colons too, so only the first one ends the kind.
            int colon = part.indexOf(':');
            address.putObject("part").put("kind", part.substring(0, colon)).put("id", part.substring(colon + 1));
        }
        if (subject.revision() != null) address.put("revision", subject.revision());
        return address;
    }

    /**
     * How the reader of these messages may see each address now.
     *
     * @param rows all messages of one answer, because one call asks each tool once
     */
    Function<JsonNode, ConversationShownSubjectDTO> shown(long workspace, List<JsonNode> rows) {
        var ids = new LinkedHashSet<Long>();
        for (var row : rows) if (row.hasNonNull("about")) ids.add(item(row.required("about")));
        var open = ids.isEmpty()
                ? Map.<Long, AdmittedWorkItemDTO>of()
                : work.shown(workspace, PersonAct.fromPrincipal(), ids);
        return about -> {
            var row = open.get(item(about));
            String id = about.required("item").asString();
            // The address of a part names a file or a heading, so it goes with the item.
            if (row == null) return new ConversationShownSubjectDTO(id, null, null, ProviderReference.UNAVAILABLE);
            var part = about.path("part");
            return new ConversationShownSubjectDTO(
                    id,
                    part.isObject()
                            ? part.required("kind").asString() + ":"
                                    + part.required("id").asString()
                            : null,
                    about.path("revision").asString(null),
                    row.reference());
        };
    }

    private static long item(JsonNode about) {
        return Long.parseLong(about.required("item").asString());
    }

    /** One answer for work that is gone, that is closed to the person and that never was. */
    private static EntityNotFoundException unavailable() {
        return new EntityNotFoundException("This work is unavailable.");
    }
}
