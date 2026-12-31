package de.tum.cit.aet.hephaestus.mentoring.conversation.web;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationLinkDTO;
import de.tum.cit.aet.hephaestus.mentoring.runtime.MentorOperations;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort.Observation;
import de.tum.cit.aet.hephaestus.work.api.AdmittedWorkService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * The observations that an answer links to. The session stores the id and the sentence of Hephaestus, so each look
 * reads the observation again for the reader.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class ConversationLinks {
    private final AssessmentPort assessments;
    private final AdmittedWorkService work;

    /** Asks the tools of the work, so the caller holds no transaction. */
    List<ConversationLinkDTO> shown(long workspace, JsonNode links) {
        if (links.isEmpty()) return List.of();
        long account = MentorOperations.account();
        var read = new LinkedHashMap<JsonNode, Observation>();
        for (var link : links)
            assessments
                    .observation(
                            workspace,
                            account,
                            UUID.fromString(link.required("id").asString()))
                    .ifPresent(observation -> read.put(link, observation));
        // One call asks each tool once for all work of the message.
        var open = work.shown(
                workspace,
                PersonAct.fromPrincipal(),
                read.values().stream()
                        .map(Observation::itemId)
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList());
        var shown = new ArrayList<ConversationLinkDTO>();
        for (var link : links) {
            var id = UUID.fromString(link.required("id").asString());
            var kind = ConversationLinkDTO.Kind.RESULT;
            var observation = read.get(link);
            // An observation that is gone or no longer the reader's shows none of the words about it.
            if (observation == null) {
                shown.add(new ConversationLinkDTO(kind, id, false, null, null, null, null, false));
                continue;
            }
            var item = observation.itemId() == null ? null : open.get(observation.itemId());
            shown.add(new ConversationLinkDTO(
                    kind,
                    id,
                    true,
                    link.required("text").asString(),
                    observation.practiceSlug(),
                    item == null ? null : observation.itemId(),
                    item == null ? null : item.reference(),
                    item == null));
        }
        return shown;
    }
}
