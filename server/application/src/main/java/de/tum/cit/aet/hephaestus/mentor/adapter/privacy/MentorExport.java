package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Section;
import de.tum.cit.aet.hephaestus.mentor.adapter.FeedbackExportAdapter;
import de.tum.cit.aet.hephaestus.mentor.conversation.adapter.ConversationExportAdapter;
import de.tum.cit.aet.hephaestus.mentor.conversation.adapter.TeamMessageExportAdapter;
import de.tum.cit.aet.hephaestus.mentor.memory.PersonalGoalExportAdapter;
import de.tum.cit.aet.hephaestus.mentor.plan.MentoringPlanExportAdapter;
import de.tum.cit.aet.hephaestus.mentor.slack.adapter.SlackPersonalContextErasureAdapter;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MentorExport {
    private final ConversationExportAdapter conversations;
    private final TeamMessageExportAdapter team;
    private final FeedbackExportAdapter feedback;
    private final PersonalGoalExportAdapter goals;
    private final SlackPersonalContextErasureAdapter context;
    private final MentoringPlanExportAdapter plans;
    private final ObjectMapper mapper;

    List<Section> sections(long accountId) {
        var goal = goals.goal(accountId);
        return List.of(
                new Section("conversationMessages", mapper.valueToTree(conversations.messages(accountId))),
                new Section("teamMessages", mapper.valueToTree(team.messages(accountId))),
                new Section("feedbackReceived", mapper.valueToTree(feedback.received(accountId))),
                new Section("feedbackResponses", mapper.valueToTree(feedback.responses(accountId))),
                new Section("personalGoal", mapper.valueToTree(goal == null ? null : goal.words())),
                new Section("personalGoalWorkspace", mapper.valueToTree(goal == null ? null : goal.workspaceSlug())),
                new Section("slackPersonalContext", mapper.valueToTree(context.grants(accountId))),
                new Section("mentoringPlanMilestones", mapper.valueToTree(plans.milestones(accountId))));
    }
}
