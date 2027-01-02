package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.RecurringFeedbackTexts;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.RecurringFeedbackTexts.Due;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.RecurringFeedbackTexts.Text;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** Gives a personal session the recurring feedback that it can write now, and takes the text. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class PersonalRecurringFeedback {
    private final RecurringFeedbackTexts texts;

    /** Asks the tools of the work, so the caller holds no transaction. */
    JsonNode answer(long workspace, long account, JsonNode body) {
        var answer = JsonNodeFactory.instance.objectNode();
        if (!body.has("feedback")) {
            texts.due(workspace, account).stream().findFirst().ifPresent(one -> write(answer.putObject("due"), one));
            return answer;
        }
        var feedback = body.path("feedback");
        var refused = texts.save(
                workspace,
                account,
                UUID.fromString(SessionCalls.text(feedback, "id")),
                new Text(
                        SessionCalls.text(feedback, "headline"),
                        SessionCalls.text(feedback, "text"),
                        SessionCalls.text(feedback, "nextStep")),
                looked(body.get("looked")));
        refused.ifPresent(reason -> answer.put("refused", reason));
        return answer.put("saved", refused.isEmpty());
    }

    /** Without the names the session cannot say what it had looked at. */
    private static @Nullable Set<String> looked(@Nullable JsonNode names) {
        if (names == null) return null;
        var looked = new HashSet<String>();
        names.forEach(name -> looked.add(name.asString()));
        return looked;
    }

    private static void write(ObjectNode node, Due due) {
        node.put("id", due.id().toString()).put("name", due.name()).put("question", due.question());
        var work = node.putArray("work");
        for (var one : due.work()) {
            var piece = work.addObject()
                    .put("item", Long.toString(one.item()))
                    .put("at", one.at().toString())
                    .put("answer", one.answer());
            if (one.name() != null) piece.put("name", one.name());
            var statements = piece.putArray("statements");
            one.statements().forEach(statements::add);
        }
    }
}
