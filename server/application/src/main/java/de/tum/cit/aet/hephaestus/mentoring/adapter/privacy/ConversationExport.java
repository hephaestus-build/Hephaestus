package de.tum.cit.aet.hephaestus.mentoring.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.PortableField;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Section;
import de.tum.cit.aet.hephaestus.mentoring.export.ConversationContent;
import de.tum.cit.aet.hephaestus.mentoring.plans.MentoringPlanExportAdapter;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ConversationExport {
    private final MentoringPlanExportAdapter plans;
    private final ObjectMapper mapper;

    private final List<ConversationContent> content;

    List<Section> sections(long accountId) {
        var sections = new ArrayList<Section>();
        for (var part : content) sections.addAll(part.sections(accountId, mapper));
        sections.add(
                new Section(PortableField.MENTORING_PLAN_MILESTONES, mapper.valueToTree(plans.milestones(accountId))));
        return List.copyOf(sections);
    }
}
