package de.tum.cit.aet.hephaestus.mentoring.privacy.adapter;

import de.tum.cit.aet.hephaestus.mentoring.privacy.export.ConversationContent;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Section;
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
    private final ObjectMapper mapper;

    private final List<ConversationContent> content;

    List<Section> sections(long accountId) {
        var sections = new ArrayList<Section>();
        for (var part : content) sections.addAll(part.sections(accountId, mapper));
        return List.copyOf(sections);
    }
}
