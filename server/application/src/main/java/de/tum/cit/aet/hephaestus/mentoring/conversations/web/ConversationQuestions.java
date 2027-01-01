package de.tum.cit.aet.hephaestus.mentoring.conversations.web;

import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationAgentProperties;
import de.tum.cit.aet.hephaestus.mentoring.sessions.PersonalSessionOperations;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Gives a question from the app to the personal session of the person who asks. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class ConversationQuestions {
    private final PersonalSessionOperations operations;
    private final ConversationTimeline timeline;
    private final ConversationSubjects subjects;
    private final ConversationAgentProperties properties;
    private final Clock clock;

    /** The stored question with its turn. */
    JsonNode ask(long workspace, String conversation, ConversationTurnRequestDTO request) {
        if (request.text().length() > properties.maxPromptChars())
            throw new InvalidInputException("Your message is too long.");
        long account = PersonalSessionOperations.account();
        var at = clock.instant();
        String id = request.requestId().toString();
        var parent = request.parentEntryId();
        var input = operations.said(
                account,
                parent == null ? conversation : "thread:" + parent,
                operations.input("app"),
                id,
                at,
                request.text());
        var message = input.withObject("message");
        if (parent != null) message.put("replyTo", parent.toString());
        if (request.about() != null) message.set("about", subjects.asked(workspace, request.about()));
        operations.submit(workspace, account, id, at, input);
        return timeline.find(workspace, "submission", request.requestId());
    }
}
