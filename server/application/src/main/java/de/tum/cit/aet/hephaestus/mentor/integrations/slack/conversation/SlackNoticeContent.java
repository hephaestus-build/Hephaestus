package de.tum.cit.aet.hephaestus.mentor.integrations.slack.conversation;

import com.slack.api.model.block.LayoutBlock;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.actions.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.actions.action.ActionEnded;
import de.tum.cit.aet.hephaestus.actions.action.ActionState;
import de.tum.cit.aet.hephaestus.actions.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.actions.action.AgentActions;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyLocations;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.conversation.SlackMessageContent.Receipt;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.onboarding.SlackOnboardingService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Who may get a notice, what it shows, and what its end changes. An answer of the Mentor is such a notice. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SlackNoticeContent {
    private final AgentActions actions;
    private final FeedbackCopyLocations locations;
    private final ObjectMapper mapper;
    private final MessageTeams connections;
    private final ObjectProvider<SlackOnboardingService> onboarding;
    /** A server without the agent runtime has none. */
    private final ObjectProvider<MentorSlack> mentors;

    boolean mayGo(long workspaceId, SlackNotice notice) {
        if (notice.mentor() == null) return true;
        var mentor = mentors.getIfAvailable();
        return mentor != null && mentor.current(workspaceId, notice);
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

    /** Whether an answer of the Mentor waits, because Slack refuses the token for now. */
    boolean tokenRefused(ActionAttempt attempt, SlackNotice notice) {
        return notice.mentor() != null
                && !attempt.writeStarted()
                && connections
                        .findUse(Objects.requireNonNull(attempt.workspaceId()))
                        .tokenRefused();
    }

    List<LayoutBlock> blocks(SlackNotice notice) {
        return notice.linkAccount() ? onboarding.getObject().linkCtaBlocks() : List.of();
    }

    /**
     * Only an answer of the Mentor has an owner. The delivery key stays with the original account. The subject follows a
     * verified account claim.
     */
    void ended(ActionEnded ended) {
        if (!ended.idempotencyKey().contains(":mentor:")) return;
        long workspace = Objects.requireNonNull(ended.workspaceId());
        var key = ended.idempotencyKey().split(":", -1);
        if (key.length != 8
                || !"slack_notice".equals(key[0])
                || !Long.toString(workspace).equals(key[1])
                || !"mentor".equals(key[5])) throw new IllegalStateException("Invalid mentor notice key");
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
        mentors.ifAvailable(mentor -> mentor.ended(ended, key[7], receipt != null));
    }
}
