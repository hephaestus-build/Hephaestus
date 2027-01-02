package de.tum.cit.aet.hephaestus.mentoring.conversations.web;

import de.tum.cit.aet.hephaestus.context.queries.AdmittedWorkService;
import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationLinkDTO;
import de.tum.cit.aet.hephaestus.mentoring.sessions.PersonalSessionOperations;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.AssessmentPort.Check;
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
 * The checks that an answer links to. The session stores the id and the sentence of Hephaestus, so each look
 * reads the check again for the reader.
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
        long account = PersonalSessionOperations.account();
        var read = new LinkedHashMap<JsonNode, Check>();
        for (var link : links)
            assessments
                    .check(
                            workspace,
                            account,
                            UUID.fromString(link.required("id").asString()))
                    .ifPresent(check -> read.put(link, check));
        // One call asks each tool once for all work of the message.
        var open = work.shown(
                workspace,
                PersonAct.fromPrincipal(),
                read.values().stream()
                        .map(Check::itemId)
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList());
        var shown = new ArrayList<ConversationLinkDTO>();
        for (var link : links) {
            var id = UUID.fromString(link.required("id").asString());
            var kind = ConversationLinkDTO.Kind.CHECK;
            var check = read.get(link);
            // A check that is gone or no longer the reader's shows none of the words about it.
            if (check == null) {
                shown.add(new ConversationLinkDTO(kind, id, false, null, null, null, null, false));
                continue;
            }
            var item = check.itemId() == null ? null : open.get(check.itemId());
            shown.add(new ConversationLinkDTO(
                    kind,
                    id,
                    true,
                    link.required("text").asString(),
                    check.practiceSlug(),
                    item == null ? null : check.itemId(),
                    item == null ? null : item.reference(),
                    item == null));
        }
        return shown;
    }
}
