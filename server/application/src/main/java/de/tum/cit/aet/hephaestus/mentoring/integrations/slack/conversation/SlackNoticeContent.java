package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation;

import com.slack.api.model.block.LayoutBlock;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.actions.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.actions.action.ActionEnded;
import de.tum.cit.aet.hephaestus.actions.action.ActionResult;
import de.tum.cit.aet.hephaestus.actions.action.ActionState;
import de.tum.cit.aet.hephaestus.actions.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.actions.action.AgentActions;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackCopyLocations;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackMessageContent.Receipt;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.onboarding.SlackOnboardingService;
import de.tum.cit.aet.hephaestus.platform.markdown.ModelLinks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.contract.LinkHosts;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Who may get a notice, what it shows, and what its end changes. An answer of Hephaestus is such a notice. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SlackNoticeContent {
    /** The session stores an answer right after the call that brings it here. */
    private static final Duration NOT_STORED_YET = Duration.ofSeconds(3);

    private static final int LOOKS_FOR_THE_ANSWER = 10;
    private static final Duration NO_SESSION = Duration.ofMinutes(1);

    private final AgentActions actions;
    private final FeedbackCopyLocations locations;
    private final ObjectMapper mapper;
    private final MessageTeams connections;
    private final ObjectProvider<SlackOnboardingService> onboarding;
    private final LinkHosts linkHosts;
    private final Workspaces workspaces;
    /** A server without the agent runtime has none. */
    private final ObjectProvider<SlackConversation> mentors;

    boolean mayGo(long workspaceId, SlackNotice notice) {
        if (notice.personal() == null) return true;
        var personal = mentors.getIfAvailable();
        return personal != null && personal.current(workspaceId, notice);
    }

    /** Null when the notice can go. */
    @Nullable
    ActionStopReason refusal(ActionAttempt attempt, SlackNotice notice) {
        long workspaceId = Objects.requireNonNull(attempt.workspaceId());
        var recipient = attempt.nativeRecipient();
        if (recipient == null
                || connections
                        .findActive(workspaceId)
                        .filter(team -> team.teamId().equals(recipient.teamId()))
                        .isEmpty()) return ActionStopReason.RECIPIENT_UNAVAILABLE;
        return notice.linkAccount() && onboarding.getIfAvailable() == null ? ActionStopReason.NOT_CONFIGURED : null;
    }

    /** Slack refuses the token now. Only an answer of Hephaestus waits for it. */
    boolean waitsForToken(ActionAttempt attempt, SlackNotice notice) {
        return notice.personal() != null
                && connections
                        .findUse(Objects.requireNonNull(attempt.workspaceId()))
                        .tokenRefused();
    }

    /**
     * What stops an answer of Hephaestus although its write is marked; null when it goes. The session is the one place
     * that knows whether the answer still stands: it can have removed it with a message that the answer rests on, or
     * have answered in other words. Its call that withdraws the answer here can arrive later.
     */
    @Nullable
    ActionResult heldBack(ActionAttempt attempt, SlackNotice notice) {
        if (notice.personal() == null) return null;
        var personal = mentors.getIfAvailable();
        var stands = personal == null
                ? SlackConversation.Stands.UNKNOWN
                : personal.stands(Objects.requireNonNull(attempt.workspaceId()), attempt.idempotencyKey(), notice);
        return switch (stands) {
            case YES -> null;
            case NO -> new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
            // The answers behind this one in the direct message must not wait for an answer that never comes.
            case NOT_STORED ->
                attempt.epoch() < LOOKS_FOR_THE_ANSWER
                        ? new ActionResult.NotWritten(NOT_STORED_YET)
                        : new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
            case UNKNOWN -> new ActionResult.NotWritten(NO_SESSION);
        };
    }

    /** What Slack shows, and the plain text of it for a notification. */
    record Shown(List<LayoutBlock> blocks, String text) {}

    /**
     * An answer of Hephaestus is a text of a model, so the link rule applies to it. The first one in a direct message
     * says that an AI system wrote it.
     */
    Shown shown(ActionAttempt attempt, SlackNotice notice) {
        if (notice.personal() == null)
            return new Shown(notice.linkAccount() ? onboarding.getObject().linkCtaBlocks() : List.of(), notice.text());
        long workspaceId = Objects.requireNonNull(attempt.workspaceId());
        var hosts = linkHosts.of(workspaceId);
        var blocks = SlackConversationPosts.answer(notice.text(), hosts);
        String text = SlackConversationPosts.notification(ModelLinks.neutralize(notice.text(), hosts));
        String lane = SlackNoticeActions.lane(workspaceId, notice.channelId());
        if (actions.existsDoneInLane(workspaceId, lane, SlackNoticeActions.PERSONAL)) return new Shown(blocks, text);
        String workspace =
                workspaces.find(workspaceId).map(WorkspaceFacts::displayName).orElse(null);
        return new Shown(
                Stream.concat(blocks.stream(), SlackConversationPosts.aiLabelBlocks(workspace).stream())
                        .toList(),
                text + " " + SlackConversationPosts.escape(SlackConversationPosts.aiLabel(workspace)));
    }

    /**
     * Only an answer of Hephaestus has an owner. The delivery key stays with the original account. The subject follows a
     * verified account claim.
     */
    void ended(ActionEnded ended) {
        if (!ended.idempotencyKey().contains(SlackNoticeActions.PERSONAL)) return;
        long workspace = Objects.requireNonNull(ended.workspaceId());
        var key = ended.idempotencyKey().split(":", -1);
        if (key.length != 9
                || !"slack_notice".equals(key[0])
                || !Long.toString(workspace).equals(key[1])
                || !"personal".equals(key[5])) throw new IllegalStateException("Invalid personal notice key");
        var receipt = ended.state() == ActionState.DONE && ended.readbackRef() != null
                ? Receipt.from(mapper, ended.readbackRef())
                : null;
        if (ended.state() == ActionState.DONE || ended.state() == ActionState.UNCERTAIN)
            actions.subjectAccount(workspace, ended.id())
                    .ifPresent(owner -> locations.keepSlackAnswer(
                            workspace,
                            owner,
                            ended.id(),
                            receipt == null
                                    ? SlackReplyDeletion.possible(key[2], key[3], key[4])
                                    : SlackReplyDeletion.locator(
                                            key[2],
                                            receipt.channelId(),
                                            receipt.ts(),
                                            ended.id().toString())));
        mentors.ifAvailable(personal -> personal.ended(ended, key[7], receipt != null));
    }
}
