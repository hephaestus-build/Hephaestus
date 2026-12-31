package de.tum.cit.aet.hephaestus.mentoring.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.PortableField;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Section;
import de.tum.cit.aet.hephaestus.mentoring.export.MentorContent;
import de.tum.cit.aet.hephaestus.mentoring.memory.PersonalGoalExportAdapter;
import de.tum.cit.aet.hephaestus.mentoring.plan.MentoringPlanExportAdapter;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MentorExport {
    private final PersonalGoalExportAdapter goals;
    private final MentoringPlanExportAdapter plans;
    private final ObjectMapper mapper;

    private final List<MentorContent> content;

    List<Section> sections(long accountId) {
        var goal = goals.goal(accountId);
        var sections = new ArrayList<Section>();
        for (var part : content) sections.addAll(part.sections(accountId, mapper));
        sections.add(new Section(PortableField.PERSONAL_GOAL, mapper.valueToTree(goal == null ? null : goal.words())));
        sections.add(new Section(
                PortableField.PERSONAL_GOAL_WORKSPACE, mapper.valueToTree(goal == null ? null : goal.workspaceSlug())));
        sections.add(
                new Section(PortableField.MENTORING_PLAN_MILESTONES, mapper.valueToTree(plans.milestones(accountId))));
        return List.copyOf(sections);
    }
}
