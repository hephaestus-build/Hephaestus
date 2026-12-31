package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.actions.action.ActionEnded;
import de.tum.cit.aet.hephaestus.actions.action.ActionState;
import de.tum.cit.aet.hephaestus.actions.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.actions.action.AgentActions;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationSlackMessages;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationSlackReplies;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentoring.conversation.turn.ConversationTurnCompletion;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackCopyLocations;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackMessageContent.Receipt;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** What a finished Slack message leaves behind: where the post is, and that a turn was answered. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SlackMessageEnds {
    private final AgentActions actions;
    private final FeedbackCopyLocations locations;
    private final ConversationSlackMessages messages;
    private final ConversationTurnCompletion completion;
    private final ObjectMapper mapper;

    /** The delivery key stays with the original account. The subject follows a verified account claim. */
    void mentorNotice(ActionEnded ended, @Nullable MentorSlack mentor) {
        long workspace = Objects.requireNonNull(ended.workspaceId());
        var key = ended.idempotencyKey().split(":", -1);
        if (key.length != 8
                || !"slack_notice".equals(key[0])
                || !Long.toString(workspace).equals(key[1])
                || !"mentor".equals(key[5])) throw new IllegalStateException("Invalid mentor notice key");
        var receipt = ended.state() == ActionState.DONE && ended.readbackRef() != null
                ? Receipt.from(mapper, ended.readbackRef())
                : null;
        if (ended.state() == ActionState.DONE || ended.state() == ActionState.UNCERTAIN) {
            var owner = actions.subjectAccount(workspace, ended.id());
            if (owner.isPresent()) {
                locations.keepSlackAnswer(
                        workspace,
                        owner.orElseThrow(),
                        ended.id(),
                        receipt == null
                                ? SlackReplyDeletion.possible(key[2], key[3], key[4])
                                : SlackReplyDeletion.locator(
                                        key[2],
                                        receipt.channelId(),
                                        receipt.ts(),
                                        ended.id().toString()));
            }
        }
        if (mentor != null) mentor.ended(ended, key[7], receipt != null);
    }

    void reply(ActionEnded ended) {
        long workspace = Objects.requireNonNull(ended.workspaceId());
        UUID entry = ConversationSlackReplies.entryOf(ended.idempotencyKey());
        Receipt receipt = ended.state() == ActionState.DONE && ended.readbackRef() != null
                ? Receipt.from(mapper, ended.readbackRef())
                : null;
        messages.turnForQuestion(workspace, entry).ifPresent(turn -> {
            if (turn.getStatus() != ConversationTurn.Status.DONE) return;
            if (receipt != null) {
                var delivered = messages.slackTurn(workspace, turn.getId());
                // An answer redacted since the post is still in Slack, and the reply can no longer tell what it showed.
                if (delivered.isEmpty() || delivered.get().answerRedacted()) {
                    UUID taken = turn.getId();
                    messages.linkTakenBack(workspace, taken, receipt.ts());
                    return;
                }
                var answer = delivered.get();
                if (answer.answerId() != null) messages.link(workspace, answer.answerId(), receipt.ts());
            } else if (ended.state() != ActionState.UNCERTAIN) {
                if (ended.state() != ActionState.DONE) messages.forgetDestination(workspace, entry);
                if (ended.reason() == ActionStopReason.SILENCED) completion.recordSilenced(workspace, turn.getId());
            }
        });
    }
}
