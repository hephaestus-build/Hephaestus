package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.context.entities.items.contract.OpenableItems;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.AssessmentPort;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** What a question is about, as it is when the turn that answers it starts. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class PersonalSubjects {
    private final OpenableItems work;
    private final AssessmentPort assessments;

    /** Asks the tools, so the caller holds no transaction. */
    JsonNode now(long workspace, long account, JsonNode subject) {
        long item = Long.parseLong(SessionCalls.text(subject, "item"));
        var opening = work.open(workspace, account, List.of(item));
        if (!opening.items().contains(item)) return unavailable();
        var part = subject.path("part");
        if (part.path("kind").asString("").equals("check")) {
            var words = words(workspace, account, item, SessionCalls.text(part, "id"));
            return words == null ? unavailable() : state("open").put("words", words);
        }
        var seen = subject.path("revision").asString(null);
        return state(seen == null || seen.equals(opening.revisions().get(item)) ? "open" : "changed");
    }

    private static JsonNode unavailable() {
        return state("unavailable");
    }

    private static ObjectNode state(String state) {
        return JsonNodeFactory.instance.objectNode().put("state", state);
    }

    /** No other call gives Hephaestus a check by its id, so its words come with the question. */
    private @Nullable String words(long workspace, long account, long item, String id) {
        UUID checkId;
        try {
            checkId = UUID.fromString(id);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
        return assessments
                .quotedCheck(workspace, account, checkId)
                .filter(check -> check.itemId() != null && check.itemId() == item)
                .map(PersonalChecks::words)
                .orElse(null);
    }
}
